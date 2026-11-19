# ADR-0013: Notifications move into notification-service

## Status
Accepted

## Date
2026-11-19

## Context
Notifications are the next seam after moderation ([ADR-0007](0007-extract-moderation-service.md),
[ADR-0012](0012-admin-review-in-moderation-service.md)). They are already half detached: every notification is written
to the monolith's outbox as a `NotificationEvent`, travels over the `notifications` topic and is stored by the monolith's
own `NotificationConsumer`; the only synchronous part is the read side (`/api/notifications/**`), which joins the actor's
username from the `users` table. The gateway ([ADR-0009](0009-api-gateway.md)) can now route a path to another service
and the service can check tokens itself ([ADR-0010](0010-rs256-access-tokens-and-jwks.md),
[ADR-0011](0011-edge-authentication-and-rate-limit.md)), so the last obstacles are gone. What is left is two things the
monolith has and a service does not: the data (rows already written) and the usernames.

## Decision
A new service, `services/notification-service`, owns notifications. It has a database of its own, `notification`, on the
same Postgres server, its own Flyway history, port 8084, and its actuator on the management port 8094 (not routed, as in
[ADR-0012](0012-admin-review-in-moderation-service.md)).

```
monolith --outbox--> notifications --+--> monolith (NotificationConsumer, until step 4)
                                     +--> notification-service (own consumer group, own table)
```

### Migration in four steps, one PR each
The strangler fig: write to both, move the reads, delete the old.

1. **Shadow.** The service consumes the existing `notifications` topic with its own consumer group
   (`notification-service`, from the earliest offset) and writes its own `notifications` table, with the monolith's rules
   (deduplicate by `eventId`, one LIKE per recipient, actor and post). The monolith keeps serving every read. Nothing
   the user sees changes; the two tables must hold the same rows.
2. **Username copy.** The monolith publishes `user-events` through its outbox: a compacted topic, key = user id, one
   message per user created, plus a one-time seed of the existing users (a Flyway migration, the V13 and V20 pattern).
   The service keeps its own copy of `(user id, username)`.
3. **Copy, then move the reads.** A one-time copy of the existing notifications into the service, deduplicated by
   `eventId` (rows without an event id are copied once, by a rule written in that PR). Then the gateway routes
   `/api/notifications/**` to the service, which checks the token itself and answers with the monolith's JSON.
4. **Delete the old.** The monolith's notification consumer, controller and service are removed. Its table stays as the
   history of what was written before, as `moderation_decisions` did.

Step 5 is the benchmark.

### Usernames
The service joins the actor's username at **read time** from its `user-events` copy. A copy that arrives late (the
notification was stored before the user message was read) fixes itself on the next read, and a rename needs no
rewriting of notifications.

### The notification event does not change
`NotificationEvent` on `notifications` stays as it is in v3: `type`, `recipientUserId`, `actorUserId`, `postId`,
`eventId`. Turning it into domain events (`engagement-events`, where the service decides who is notified) is deferred
to v5, when the services that own likes, comments and follows exist. v3 changes one thing at a time, so the benchmark
can attribute a difference to the move and not to a new event design.

### Budget for v3
The application budget stays 4 CPUs and 2 GiB, split four ways:

| Container | CPUs | Memory |
|-----------|------|--------|
| monolith | 2.25 | 896 MiB |
| api-gateway | 0.75 | 384 MiB |
| moderation-service | 0.5 | 512 MiB |
| notification-service | 0.5 | 256 MiB |

The memory is the main risk: in v2 moderation-service already sat at 510 of 512 MiB. The split is applied to `bench/`
in the benchmark PR, not before.

### Prediction (checked in step 5)
- **Like to notification, p50: about the same as v2 (412 ms).** The path (outbox, Kafka, consumer) does not change; only
  the process that runs the consumer does.
- **Mixed-scenario p95: about 10 ms.**
- **Memory: may not fit 256 MiB without heap tuning.** A third Spring Boot JVM with JPA, Kafka and tracing is what
  moderation-service needed 512 MiB for, though it holds no model client.

### What is not done
No SSE or push, no domain events, no change for the frontend (the URLs and the JSON stay the same).

## Alternatives considered
- **Put the username into the notification event** - rejected: it goes stale after a rename, it widens an event that
  v3 wants unchanged, and v5's identity-service will publish `user-events` anyway, so the copy would be built twice.
- **The service asks the monolith for usernames when it answers** - rejected: request-time coupling; a monolith outage
  would take the notification list down, which is what ADR-0012 avoided for the review queue.
- **Move the data first and the consumer later** - rejected: for a while nothing would write the new table and the old
  one would be the only truth with no way to compare. Starting with the consumer lets both tables be compared row by row
  before anything depends on the new one.
- **Domain events now (`engagement-events`)** - rejected for v3: it changes the producers in three packages and the
  consumer at once, and the benchmark could not say which change moved a number.

## Consequences
- For the length of steps 1 and 2 every notification is stored twice. That is the price of being able to compare, and it
  ends in step 4.
- The service's table has no foreign keys: users and posts live in other databases. A notification for a user or post
  that no longer exists is not rejected; this is the same trade made for `review_items`.
- Deploy order for step 1 is free: the service reads `notifications` from the beginning, so a late start only means a
  longer backlog. Nothing in the monolith depends on it.
- Until step 3 nobody reads the service's table; a bug there is visible only to a comparison (the live check of the PR).
