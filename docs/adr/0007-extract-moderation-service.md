# ADR-0007: Extract automatic moderation into moderation-service

## Status
Accepted

## Date
2026-11-14

## Context
[ADR-0003](0003-async-moderation-via-kafka.md) made moderation asynchronous, but the consumer still lived inside the
monolith: it read `post-uploaded`, loaded the post from the monolith's database, downloaded the photo, called the NSFW
model ([ADR-0004](0004-self-hosted-nsfw-model.md)), and wrote the verdict back into `posts`. That is the first piece
to leave the monolith (v1 of the split): it is the only part with its own heavy dependency (the model), it scales
differently from the API, and it is the cleanest seam, because everything it needs already travels in an event.

The old consumer also had two defects that the move is a chance to remove:

1. **Check-then-save was not atomic.** It read the status, called the model, then saved. Two deliveries of the same
   event (at-least-once delivery, or the sweeper asking again) could both pass the check, call the model twice and
   publish the rejection notification twice.
2. **The status write and the notification were separate transactions.** `postRepository.save` committed, then the
   notification was written to the outbox. A crash in between left a REJECTED post whose author was never told.

## Decision
Automatic moderation becomes its own service, `services/moderation-service`, with its own database. The monolith
never calls the model again.

```
monolith --outbox--> post-uploaded --> moderation-service --(one transaction: result + outbox row)--> post-moderated --> monolith
                                       (Garage read-only, NudeNet)                                                       PostModeratedConsumer
```

- **Questions and answers are events** ([ADR-0006](0006-shared-libraries-hold-contracts.md)).
  `post-uploaded {postId, authorId, mediaKey}` is the question; `post-moderated {postId, verdict, score}` (verdict
  SAFE, FLAGGED or REJECTED) is the answer. `libs/events` holds both, with the logical name `post-moderated`.
- **moderation-service** (`com.instaklon.moderationservice`, port 8081, actuator only) consumes `post-uploaded` in
  its own group `moderation-service`. For each message:
  1. A result for the post already stored: the stored verdict is announced again, with no model call.
  2. No `mediaKey` (a message written before the field existed): logged, counted
     (`instaklon.moderation.skipped{reason=no_media_key}`) and skipped, not dead-lettered. If that post is still
     PENDING the monolith's sweeper asks again with every field.
  3. Otherwise it downloads the photo from Garage, calls the model (timer `instaklon.moderation.model.call`) and, in
     **one transaction**, inserts the result into `moderation_results` and writes the `post-moderated` outbox row.
     The insert is `ON CONFLICT (post_id) DO NOTHING`: a concurrent duplicate loses without failing and announces
     what the winner stored.
  4. A failing model or storage call throws; the shared error handler retries and then dead-letters the message.
- **The monolith's `PostModeratedConsumer`** applies the verdict in one transaction: a conditional
  `UPDATE posts SET status = :new WHERE id = :id AND status = 'PENDING'`. If a row changed it counts
  `instaklon.moderation.verdicts{verdict}` (same name and tag as before) and, for REJECTED, writes the POST_REJECTED
  notification to the outbox in that same transaction. If no row changed (already decided, decided by an admin,
  repeated, unknown post) it does nothing. The sweeper (`PendingPostSweeper`) and the admin review endpoints
  (`AdminModeration*`) are unchanged and stay in the monolith.
- **Each service writes only its own data.** The monolith owns `posts`; moderation-service owns `moderation_results`
  and its own `outbox_events` in the database `moderation` (same Postgres server, separate database, own Flyway
  history).
- **Shared Kafka wiring lives in `libs/outbox`**, as `EventSerializationAutoConfiguration`, next to the outbox (the one
  infrastructure exception of ADR-0006). Both services must agree on the wire format (logical `__TypeId__` names,
  legacy aliases on read) and on what happens to a message nobody can process; two copies would drift, and
  `libs/events` must stay free of Spring and Kafka. The value deserializer is wrapped in `ErrorHandlingDeserializer`;
  a `DefaultErrorHandler` retries a failing record (4 attempts, exponential back-off 1 s to 10 s, `app.kafka.error-handler.*`)
  and then publishes it to `<topic>.DLT`; unreadable messages are not retried and go straight there, with their
  original bytes. A service may define its own `CommonErrorHandler`. This also fixes the monolith's existing consumers:
  before, one unreadable message on `notifications` made the consumer fail forever and stalled the topic.
  Dead-letter topics are declared (`NewTopic`) by the service that consumes the topic; they are not replayed
  automatically.
- **Cut-over in a single PR**, so a post is never moderated twice: the old consumer and the NSFW classes are deleted
  from the monolith in the same change that adds the new service.

## Alternatives considered
- **moderation-service calls an HTTP API of the monolith** to load the post and to write the verdict - rejected: it
  couples the two at request time and makes the monolith's database an API; events already carry what is needed.
- **moderation-service writes into the `posts` table** - rejected: shared tables are the monolith again, and the
  reason for the split.
- **The verdict travels back by an HTTP callback** - rejected: it needs retries and idempotence on both ends, which
  the outbox plus Kafka already give.
- **A second copy of the Kafka configuration in each service** - rejected, see above.
- **Commit offsets by hand / transactions across Kafka and Postgres** - rejected: at-least-once plus idempotent
  consumers (a primary key here, a conditional update there) is simpler and enough.

## Consequences
- **One more Kafka hop.** Upload to PUBLISHED now goes outbox, Kafka, moderation-service, outbox, Kafka, monolith: two
  relay rounds instead of one. Expected cost is about +250 ms; it will be measured in PR 6 (benchmark
  `upload_to_published`).
- **Read-only Garage access is debt until v4.** moderation-service downloads photos from the monolith's bucket with a
  key of its own that may only read. That is the smallest thing that works; when media-service owns the photos, this
  service will be given the bytes or a URL it may fetch, and the key goes away. The key's read-only status is checked by
  `scripts/setup-garage.sh` (it denies write on every run).
- **The admin queue stays in the monolith** until the v2 gateway: admins still review FLAGGED posts and restore
  REJECTED ones through the monolith, which owns `posts` and `moderation_decisions` (admin decisions only).
- **Offsets start at earliest.** moderation-service's consumer group has no offsets on its first start, so it reads
  `post-uploaded` from the beginning: nothing uploaded while it did not exist is lost, at the price that every old
  post is scored once more. The monolith ignores those verdicts (the posts are no longer PENDING). Deploy the
  service before relying on it, and expect a burst of model calls on that first start.
- **Verdicts can be sent more than once.** A duplicate `post-uploaded`, or the sweeper asking again because the answer
  never arrived, makes moderation-service announce the stored verdict again. That is harmless: the monolith applies a
  verdict only to a post that is still PENDING, so it neither changes a decided post nor notifies twice.
- **The old defects are gone.** (1) The duplicate cannot call the model twice any more: the result row's primary key
  and the check-then-insert fallback make the second delivery an announcement of the first result, and in the monolith
  the conditional `UPDATE` replaces check-then-save, so only one delivery changes the row and notifies. (2) The status
  change and the notification are written in one transaction in the monolith, and in moderation-service the result and
  its announcement are one transaction, so neither can exist without the other.
- **Failure policy is explicit.** A message that keeps failing, or cannot be read, ends in `<topic>.DLT` after a
  bounded number of attempts instead of blocking the partition. A dead-lettered `post-uploaded` is not lost to the
  user: the post stays PENDING and the sweeper asks again (up to its attempt limit); a dead-lettered `post-moderated`
  leaves the post PENDING the same way, and the next answer is re-sent from the stored result.
- **The monolith's tests no longer need the model**, and its upload-to-PUBLISHED test becomes a contract test: the
  monolith is tested by publishing `post-moderated`, moderation-service by publishing `post-uploaded`. Both together are
  checked by hand (README) until a cross-service test exists.
