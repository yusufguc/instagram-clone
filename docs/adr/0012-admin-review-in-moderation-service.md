# ADR-0012: The admin review queue moves to moderation-service

## Status
Accepted

## Date
2026-11-18

## Context
[ADR-0007](0007-extract-moderation-service.md) moved the automatic verdict into moderation-service but left the admin
review (list FLAGGED posts, approve, reject, list REJECTED posts, restore) in the monolith, because reaching a service
other than the monolith needed the gateway ([ADR-0009](0009-api-gateway.md)) and a way to check tokens elsewhere
([ADR-0010](0010-rs256-access-tokens-and-jwks.md), [ADR-0011](0011-edge-authentication-and-rate-limit.md)). Both exist now.
What the queue is about (a model verdict that needs a human) is moderation's own data, so it belongs next to the verdict.

## Decision
The browser keeps the same URLs (`/api/admin/moderation/**`); the gateway routes them to moderation-service
(`GATEWAY_MODERATION_URI`, default `http://localhost:8081`) with a route placed before the monolith's catch-all.

```
admin --> gateway --> moderation-service --(one transaction: decision + outbox row)--> post-reviewed --> monolith
                      (own state, own 401/403)                                          PostReviewedConsumer:
                                                                                        posts.status + notification
```

- **moderation-service owns the review state**, in its database (`V3__review_queue.sql`):
  - `review_items(post_id PK, author_id, author_username, caption, media_key, post_created_at, verdict FLAGGED|REJECTED,
    score null, status FLAGGED|REJECTED|PUBLISHED, created_at)`. One row per post the model did not clear; SAFE posts have
    none. `status` is what the review thinks the post's status is and moves only by a conditional
    `UPDATE ... WHERE status = :from`, so a decision is final and two admins deciding at once cannot both win (the same
    technique as the monolith's `transition`).
  - `review_decisions(id, post_id FK, admin_user_id, decision APPROVED|REJECTED|RESTORED, created_at)`, append only.
  - Queue = `status = FLAGGED` (model FLAGGED and no decision yet), oldest post first; rejected list = `status = REJECTED`
    (model REJECTED or admin REJECTED, not restored since), newest first, cursor `before`; count from the same rows.
    Limits are the monolith's: default 50 (queue) and 30 (rejected), clamped to 1..100. Two partial indexes serve them.
- **Display data travels with the question** (event-carried state). `PostUploadedEvent` gained `authorUsername`, `caption`
  and `createdAtMillis`, all nullable so messages from before still deserialize (tests for the 3-field and 1-field shapes).
  moderation-service writes the review item in the same transaction as the result and the `post-moderated` outbox row, so a
  FLAGGED post is never announced without an item. The monolith's sweeper asks again with every field.
- **Same JSON as before.** The response has the monolith's `PostResponse` fields, so the frontend is unchanged: `id`,
  `userId`, `authorUsername`, `caption`, `status`, `imageUrl`, `createdAt` come from the item (the admin pages use exactly
  these); `likeCount`, `commentCount` (0) and `likedByMe` (false) are what a post that was never published has and the admin
  pages do not show them; `thumbnailUrl` was already optional and is omitted. `imageUrl` is a presigned GET made by
  moderation-service with its existing read-only Garage key, for `INSTAKLON_MEDIA_PUBLIC_ENDPOINT` (the address the browser
  uses, as in the monolith), valid for 3600 s.
  _Superseded: since [ADR-0014](0014-media-service.md) step 3 the address comes from media-service (GetSignedUrls, one call per page); moderation-service has no Garage key._
- **Decision flow.** `POST .../approve|reject|restore` checks the transition against the service's own state (approve and
  reject only a FLAGGED item, restore only a REJECTED one) and, in one transaction, moves the item, appends the decision and
  writes a `post-reviewed` outbox row `{postId, decision, adminId, decidedAtMillis}` (key = post id, DLT like the others).
  Answers: 204; 404 if the review has never seen the post; 409 if it is in the wrong state (including a decision already made);
  401 with an empty body without a valid token; 403 for a signed-in non-admin.
- **The monolith's `PostReviewedConsumer`** is the only writer of `posts.status` and the author's notification. In one
  transaction it runs a conditional `UPDATE ... WHERE status IN (...)` (`transitionFromAny`): APPROVED, PENDING or
  FLAGGED to PUBLISHED; REJECTED, PENDING or FLAGGED to REJECTED; RESTORED, PENDING or REJECTED to PUBLISHED. When a row
  changed it publishes POST_REJECTED (reject) or POST_RESTORED (restore); approve notifies nobody, as before. The
  condition makes it idempotent: a duplicate, or a decision that no longer fits, changes and notifies nobody. A post
  deleted meanwhile is logged and ignored. The monolith's admin controller and service are removed and it stops writing
  `moderation_decisions`; **the table stays** as the history of decisions made before this change.
- **The decision is authoritative and implies the verdict.** The review item exists as soon as moderation-service
  commits, which can be before the monolith has consumed `post-moderated` (two topics, no order between them; after an
  outage the backlog can be long). A decision must never wait for that verdict or be dead-lettered because of it, or the
  two services would diverge for good (the item is decided, the post stays PENDING). So PENDING is a valid state to decide
  from, and the late `post-moderated` then finds the post no longer PENDING: `PostModeratedConsumer`'s
  `WHERE status = 'PENDING'` changes nothing and sends no rejection notification. Tested for all three decisions.
- **Backfill (V20 in the monolith, the V13 pattern).** Posts that are FLAGGED or REJECTED in the monolith but unknown to
  moderation-service (made before v1, or before this change) are written to the outbox as `review-item-seeded`
  `{postId, authorId, authorUsername, caption, mediaKey, createdAtMillis, verdict}` (verdict = the post's status at that
  moment). `ReviewSeedConsumer` inserts with `ON CONFLICT DO NOTHING`, so it never touches an item that exists and a
  repeated message or migration changes nothing. A seeded item has no score. The decision history of old posts stays in the
  monolith.
- **Security in moderation-service.** `spring-boot-starter-oauth2-resource-server`; keys from the monolith's JWKS
  (`MODERATION_JWKS_URI`, default `http://localhost:8082/.well-known/jwks.json`); RS256 only, `iss=instaklon`, zero skew;
  the role is the token's `role` claim (`ROLE_ADMIN`); `/api/admin/**` requires ADMIN by URL and by `@PreAuthorize`. The
  gateway also validates the token, and so does this service: it must not trust whoever can reach its port.
  **Unknown key id.** Spring's servlet `NimbusJwtDecoder.withJwkSetUri` refetches the key set for every token whose `kid` is
  unknown and has no cooldown (measured: 40 tokens with made-up key ids caused 40 requests to the monolith). The service uses
  a Nimbus `JWKSourceBuilder` source instead: cached for `MODERATION_JWKS_CACHE_TTL` (5 min), refetched on an unknown `kid`
  at most once per `MODERATION_JWKS_MIN_REFETCH_INTERVAL` (5 s), and serving the cached set through an outage. "Too soon to
  fetch again" after a successful fetch means an unknown key (401); before any successful fetch it stays an error (503, not a
  verdict on the token), as in the gateway. The idea is the gateway's `RefreshingJwkSource`; no shared library was made for
  two uses.
- **Actuator moved off the routed port.** moderation-service's actuator is now on `MODERATION_MANAGEMENT_PORT` (8091), so
  `:8081` carries only the admin API and nothing routed can reach metrics. Compose, `bench/`, Prometheus and `setup.sh` follow;
  both ports are published on the loopback only.

## Alternatives considered
- **The monolith keeps the queue and moderation-service pushes display data to it** - rejected: the admin API would stay on
  the side that has no reason to know about review state, and the split of ADR-0007 would be half done.
- **moderation-service asks the monolith for the post when an admin looks** - rejected: request-time coupling, and a
  monolith outage would take the queue down. Event-carried state costs a few fields on an event that exists anyway.
- **The gateway forwards the admin's identity in a header and the service trusts it** - rejected: the service would be
  open to anyone who reaches its port. It validates the token itself.
- **Admin decision applied directly by the monolith, moderation-service only listing** - rejected: two writers of review
  state, and the monolith would need the queue's data again.
- **A review item for every post, SAFE included** - rejected: a row per upload for something only a few posts need. The
  price is that approving or restoring a published, pending or never-scored post is a 404 here (it was a 409 in the monolith).

## Consequences
- **A decision takes effect on `posts` a moment later** (outbox, Kafka, consumer: about a second in development). The admin
  page already removes the card on a 204 and treats 404 and 409 alike ("already decided"), so it needs no change.
- **Display data is a snapshot.** The item shows the username and caption as they were when the post was sent. Posts cannot
  be edited and users cannot be renamed or deleted in this application today; when that changes, an event
  (`post-edited`, `user-renamed`) must update the items, or the queue shows stale data. A post deleted meanwhile still shows
  in the queue; deciding on it is a no-op in the monolith (logged) and the item then leaves the queue.
- **Old in-flight questions are skipped.** A `post-uploaded` without the display fields (written before this change and
  not yet consumed) is logged, counted (`instaklon.moderation.skipped{reason=no_display_data}`) and skipped, like one without a
  media key; the sweeper asks again with every field after five minutes. A post that already has a result and is asked again
  gets its missing review item then.
- **Deploy order.** Deploy moderation-service first (it creates the tables and reads `review-item-seeded` from the
  beginning), then the monolith (V20 queues the backfill, the new consumer starts), then the gateway route. With any other
  order the queue is briefly empty or the decision briefly unanswered, and nothing is lost: messages wait in Kafka.
- **A decision for a post that is not in the right state is dropped silently** in the monolith (debug log). That can only
  happen if the two services disagree, for example a seeded item for a post an admin changed in the monolith by hand.
- **The frontend's generated types** (`frontend/src/api/schema.d.ts`) come from the monolith's OpenAPI document, which no
  longer lists the admin endpoints. The committed file is still correct (the JSON is the same); regenerating it from the
  monolith alone would drop the admin section, so moderation-service would need to publish its own document first.
- **The benchmark sends no admin traffic**, so this change does not move its numbers; the budget split between the
  services stays for the benchmark PR.
