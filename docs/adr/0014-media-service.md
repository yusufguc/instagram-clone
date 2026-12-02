# ADR-0014: Media moves into media-service, behind the first synchronous service call

## Status
Accepted

## Date
2026-11-27

## Context
Photos are the last piece of infrastructure two services touch directly. The monolith writes them to Garage, makes the
thumbnail and signs the one-hour URLs that every feed, profile and post response carries; moderation-service reads
Garage with a read-only key to download a photo for the model and to sign URLs for the review queue. That key was a
temporary debt from ADR-0007. Unlike notifications, the callers cannot work from an event: moderation cannot score a
photo it has not got, and a feed cannot be answered without its image addresses. This is the first place in the system
where one service has to wait for another.

## Decision
A new service, `services/media-service`, owns photos: upload, thumbnail, signed URLs, download and the orphan
cleanup. It is the only holder of Garage credentials. HTTP 8085 (the browser's upload, through the gateway at
`/api/media/**`, ordered before the monolith's catch-all), gRPC 9085 (internal only, never routed), actuator 8095,
database `media`.

### gRPC for service-to-service calls
`libs/contracts` holds `media.proto` and the generated stubs, nothing else (the ADR-0006 rule for contracts).
Three calls: `Download`, `GetSignedUrls` (batched: one call per page), `CheckOwner`. A field renamed on one side breaks
the other side's build, not a request at run time. REST stays at the edge; the NSFW model stays HTTP.
A photo may be up to 10 MB and gRPC refuses messages over 4 MB by default, so the moderation-service to media-service
channel alone accepts up to 11 MB. Streaming was not chosen: moderation-service sends the whole photo to the model
anyway, so receiving it in pieces would save no memory.

### Upload in two steps
The browser uploads the photo to media-service and gets a `mediaKey`; then it creates the post with that key. The
photo's bytes never enter the monolith. media-service records who uploaded each object; the monolith asks
`CheckOwner` before it accepts a key, so nobody can post someone else's upload. An upload that is never posted is
normal now and is removed after 24 hours, with the guards of today's cleaner (dry run first, never more than half of
everything stored).

### Failure handling
Every call has a timeout and a circuit breaker (Resilience4j): Download 2 s with one retry, GetSignedUrls 300 ms with
none (the feed answers without images while media is down), CheckOwner 1 s with none (post creation answers 503).
Whichever call it is, a failed dependency (storage or database) reaches the caller as the gRPC status
`UNAVAILABLE` with a generic description, never as `UNKNOWN`. moderation-service treats an unreachable media-service like an unreachable model: the message is skipped, not
dead-lettered, and the sweeper asks again.

### Migration in six steps, one PR each
1. Shadow service, contracts, budget. 2. Ownership copy (`post-uploaded` + a one-time `media-imported` seed, the V22
pattern). 3. moderation-service reads from media-service; its Garage key is removed. 4. The monolith gets signed URLs
from media-service. 5. Two-step upload, gateway route, frontend. 6. The monolith's media code is deleted and
media-service's cleanup starts deleting. Step 7 is the benchmark.

#### Step 3 as built: an outage is skipped, not dead-lettered
The sentence under "Failure handling" that says moderation-service treats an unreachable media-service "like an
unreachable model" is about the skip only: a model error is not skipped, it is retried and then dead-lettered, and that
did not change. For media-service the rule is:
- `UNAVAILABLE`, `DEADLINE_EXCEEDED` or an open circuit: the `post-uploaded` message is acknowledged, not retried and not
  dead-lettered. The service logs a warning and counts `instaklon.moderation.skipped{reason=media_unavailable}`. The post
  stays PENDING and the monolith's sweeper asks again after five minutes.
- `NOT_FOUND` and every other status: the message goes to the error handler like any failure (4 attempts, then
  `post-uploaded.DLT`). A missing photo says something about the message, an outage does not.
- The admin queue is not a message: when `GetSignedUrls` fails or its circuit is open it answers 200 without `imageUrl`.

Resilience4j's core libraries (circuit breaker, retry 2.4.0) are wired by hand in `GrpcMediaStorage`, one breaker per call
(window of the last 20 calls, 50% failure threshold judged once 10 calls were seen, 10 s open, 3 probe calls half-open); the
Download retry sits inside its breaker, so an open circuit is never retried and a retried message is one call for the breaker.
On Download only `UNAVAILABLE` and `DEADLINE_EXCEEDED` count as failures (`NOT_FOUND` is an answer). On GetSignedUrls
every status is turned into "unavailable" and counts, so any failure makes the queue answer without images; media-service
only answers `UNAVAILABLE` on GetSignedUrls today.

Trace context travels on the gRPC call: the channel has Micrometer's client interceptor, which sends `traceparent`, so a
trace continues from moderation-service into media-service instead of starting again there.

#### Step 4 as built: the feed answers without images
The monolith no longer signs image addresses: `GrpcMediaUrls` asks media-service for them, one `GetSignedUrls` call per page
of posts (every photo and thumbnail key of the page, each once), whether the page is the feed, a profile or one post.
- The deadline is 300 ms and there is no retry. A page that waits for a second try is slow for everybody, and an answer
  without images is acceptable.
- One circuit breaker, with the settings of moderation-service's (window of the last 20 calls, 50% failure threshold judged
  once 10 calls were seen, 10 s open, 3 probe calls half-open). Every gRPC failure counts, whatever its status. An open
  circuit makes no call.
- Every failure (unavailable, too slow, circuit open) has the same result: the response is still 200, the cards have no
  `imageUrl` and no `thumbnailUrl`, one warning is logged and `instaklon.posts.images_skipped{reason=media_unavailable}`
  is counted. The class never throws, so a media-service outage cannot fail the feed.
- The channel is asked to connect at startup, but that alone was not enough: the first call after a start took 278 ms (198 ms
  of it inside media-service), hit the 300 ms deadline and the first page was answered without images (the second call
  took 61 ms, then the median was 1.3 ms). So both sides make one warm-up call at startup: the monolith calls
  `GetSignedUrls` with a dummy key on a background thread once the application is ready (it waits up to 60 s for media-service to come up, since the monolith is ready in about 7 s and media-service in about 13 s; outside the circuit
  breaker, not counted as a skipped image, a failure is only logged), and media-service signs one dummy key itself. The
  monolith starts whether media-service is running or not; gRPC keeps trying in the background.
- Recovery after an outage: with media-service down about 25 s, images came back 38 s after it restarted (19 s after it was
  ready). The cause was gRPC's reconnect backoff: the half-open probes arrived while the channel was in
  TRANSIENT_FAILURE and were rejected at once without a connection attempt. The fix is to reset the channel's connect
  backoff when the circuit goes half-open, so the probes find a connecting channel, and a probe waits for the channel to be ready (within its 300 ms deadline) instead of failing fast. The first call after the reconnect can
  still be slow (media-service's gRPC path is cold; one probe hit the 300 ms deadline), and that is accepted.
- The trace continues into media-service: the channel has Micrometer's client interceptor, which sends `traceparent`.
- The target is `INSTAKLON_MEDIA_GRPC_TARGET` (`media-service:9085` in compose and in the benchmark).

The monolith's signing code (`MediaService.presignedUrl`, the second MinIO client and `INSTAKLON_MEDIA_PUBLIC_ENDPOINT`) is
removed in this step, not in step 6, because nothing calls it any more. Upload, download, list and delete stay until step 6.

#### Step 5 as built: the photo no longer passes through the monolith
The browser sends the photo to media-service and creates the post from the key it gets back.
- `POST /api/media` (multipart part `image`, 10 MB per file and 11 MB per request, the monolith's limits) answers 201
  `{mediaKey, thumbnailKey}`. The validation, the 300 px JPEG thumbnail and the keys (`posts/<uuid><ext>`,
  `posts/thumbnails/<uuid>.jpg`) are the monolith's code, ported. A non-image is 400, and so is an image whose header says it has more than 50,000,000 pixels (refused before decoding; a
  48-megapixel phone photo passes), a file over 10 MB is 413, a storage or
  database failure is 503 with a generic message. The `media_objects` row is written with `post_id` null and the token's
  user as owner; the `post-uploaded` event that follows fills `post_id` and no longer changes the owner (the first owner stays).
- Authentication: media-service is an OAuth2 resource server like notification-service (RS256 against the monolith's JWKS,
  `MEDIA_JWKS_URI`, the owner is the token's `sub`). Only `/api/media/**` and the API document need it to be answered;
  actuator stays on 8095 and gRPC (9085) stays unauthenticated, so Spring gRPC's own security auto-configuration is excluded.
- The gateway routes `/api/media/**` to media-service before the catch-all (`/api/mediax` stays the monolith's), and
  `/v3/api-docs/media` to its API document, which `gen:api` joins with the others. The gateway streams the body and reads none of
  it, so there is no size limit of its own in the way (tested with a 10.5 MB body).
- Uploads are limited to 3 at a time in media-service (`instaklon.media.upload.max-concurrent`), because each one holds its file,
  the storage client's part buffers and a thumbnail decode in a 128 MiB heap (about 25 MiB for a 10 MB photo; the decoder skips pixels so that the longer side comes out at about 1,200, never by the width
  alone, because a 1200 x 50,000 JPEG is under 1 MB and 240 MiB decoded, and a decode never holds more than 4 million pixels); measured, 9
  simultaneous 9 MB uploads ran it out of memory. The others wait up to 5 s (`instaklon.media.upload.wait`, under the gateway's
  30 s response timeout), then get 503 `{"error":"photo service is busy, try again"}` with `Retry-After: 2`, counted as
  `instaklon.media.upload.rejected{reason=busy}`. An `Error` such as an OutOfMemoryError is never reported as an unavailable
  dependency: `MediaStorage` rethrows it and the answer is 500.
- Garage: media-service's key now has read and write (never owner) in `scripts/setup-garage.sh` and the benchmark; the monolith
  keeps its own key until step 6. It still never creates the bucket.
- `POST /api/posts` takes JSON `{mediaKey, caption}` and, before saving, calls `CheckOwner`: deadline 1 s, no retry, a circuit
  breaker of its own with the settings of the signed-URLs one (window of 20, 50% judged after 10 calls, 10 s open, 3 probes),
  the same single channel, connect backoff reset when it half-opens. `GrpcMediaUrls` became `MediaServiceClient` for this.
  "Not owned" and "no such key" are one answer, 400 `mediaKey is not valid`, and not a failure for the breaker. Unavailable, too
  slow or circuit open is a `MediaUnavailableException`, mapped to 503 in the global handler and counted as
  `instaklon.posts.create_unavailable{reason=media_unavailable}`; nothing is saved on a key nobody could check. A key that
  already has a post (V24) is 409, answered only after the ownership check. The post stores the reply's thumbnail key and the
  rest (outbox event, response) is as before. A failed save deletes nothing: the upload stays valid, and the frontend retries
  with the same key after a 503 instead of uploading again.
- The multipart `POST /api/posts` stays until step 6 and is marked deprecated (on its request body in the API document, as
  the two variants are one operation). Nothing in the frontend or the benchmark calls it.
- The benchmark makes two requests in `setup()` and in `uploadPipeline`; `upload_to_published` starts at the first.
- Uploads that are never posted are now normal. media-service deletes nothing before step 6. The monolith's own cleaner is
  still running, though, and it lists the whole bucket: it removes any object no post points to once it is older than 24 hours,
  so an unposted upload is gone after a day while its `media_objects` row stays (a key posted after more than a day would pass
  `CheckOwner` and point to nothing). Step 6 has to settle that, by moving the cleanup into media-service together with its rows.
- Memory: media-service now holds an upload in memory (the 10 MB file and, while the thumbnail is made, a decoded image), in
  a heap of 128 MiB. The decoder is asked for at most four times the thumbnail's width (a whole number of pixels skipped), so a
  48-megapixel photo is not decoded at full size. Concurrent uploads are limited to 3 at a time (see above).

#### Step 6 as built: the monolith has no media code, media-service cleans up
**Deleted from the monolith:** the multipart `POST /api/posts` (a multipart request now has no handler and is answered 415),
`MediaService`, `MediaConfig`, `OrphanMediaCleaner`, `UploadedMedia`, the MinIO dependency, the `media:` Garage settings and the
`app.media` cleanup settings (`grpc-target` and the timeouts stay). Its tests no longer need a Garage: posts in the integration
tests are created from a media key, and the fake media-service owns every key.

**`claimed_at` (migration V2).** When `CheckOwner` confirms the caller owns a key it sets `claimed_at = now()` on the row, in the
same statement (`UPDATE ... RETURNING`); an answer for a missing key or someone else's key touches nothing and stays one answer.
The reason: `post_id` reaches media-service only later, through the `post-uploaded` event, so for a short time a photo that was
just posted still looks unposted, and if that consumer is down or lagging for longer than the grace (Kafka out for a day), a
published post's row keeps a null `post_id`. So a claimed row is never cleaned up automatically, whatever its age: only rows that
were never claimed are candidates. The accepted cost: a photo whose `CheckOwner` passed but whose post was never saved stays (rare;
the frontend retries with the same key).

**The cleanup** (`cleanup/OrphanMediaCleaner`, a port of the monolith's: own daemon thread, same guard and wording) runs
`instaklon.media.cleanup.initial-delay` PT10M, `interval` PT6H, with `orphan-grace` PT24H, `max-orphan-share` 0.5 and `dry-run`
false (env `MEDIA_CLEANUP_*`). One pass has cutoff = now - grace:
- Referenced keys: the photo and thumbnail of every row that has a `post_id`, or was ever claimed, or was
  created at or after the cutoff.
- Orphan rows: `post_id` null, never claimed, created before the cutoff.
- Orphan files: stored objects (prefix `posts/`) written before the cutoff whose key is not referenced; this covers the objects of
  orphan rows and objects that have no row at all. Lookups are made in batches of 500 keys.
- Guard: when the orphan files are more than 50 and more than `max-orphan-share` of everything stored, nothing is deleted, an
  error is logged (more likely the wrong database than litter) and `instaklon.media.cleanup.refused` is counted. A dry run only
  logs what it would delete.
- Deleting, orphan rows first: each row is deleted only if it is still an orphan (`post_id` null and `claimed_at` null), and
  that delete is committed on its own. Then its two objects are deleted, best effort: a failed object delete is logged and
  counted (`instaklon.media.cleanup.failed{kind=file}`) but does not bring the row back; the leftover is a file without a row,
  nobody can claim it, and the next pass removes it. A row posted or claimed since the scan is left alone with its objects. A
  `CheckOwner` that runs before the row delete claims the row, so the re-check keeps it; one that runs after finds no row and
  answers as for a missing key.
- Then the files: only old files that no row references at all (as photo or thumbnail, in any state) are deleted. The
  candidates are the old listed files minus every key that has any row, minus the keys whose rows this pass just deleted; right
  before deleting, a batch of 500 is checked again, because a row can appear for an old key through the `media-imports` or
  `post-uploaded` upsert. A key that is already missing counts as deleted.
  Counted as `instaklon.media.cleanup.deleted{kind=file|row}`.

This closes the gaps step 5 left: a row can no longer outlive its objects (the row goes first, so a row never points at a photo the cleanup has deleted), and a key older than a day cannot
pass `CheckOwner` and point to nothing (a never-claimed row is deleted after the grace, and a claim makes it permanent).

**Keys.** The monolith's Garage key is no longer imported or granted by `scripts/setup-garage.sh` or the benchmark; media-service's
key (read and write, not owner) is the only one. An existing installation keeps the old key until `garage key delete --yes
GKe81be038c656c93a3a01f83e` is run by hand (the command is in the script).

### Budget for v4
_Superseded: the memory column and the JVM settings changed in [ADR-0015](0015-memory-budget-without-swap.md) after it turned out the old limits had swap on top._
_Superseded again: from v4 the application has 3 GiB, and the memory limits are those of [ADR-0016](0016-memory-budget-3-gib.md)._

| Container | CPUs | Memory |
|-----------|------|--------|
| monolith | 2.0 | 768 MiB |
| api-gateway | 0.75 | 384 MiB |
| moderation-service | 0.25 | 384 MiB |
| notification-service | 0.5 | 256 MiB |
| media-service | 0.5 | 256 MiB |

### Prediction (checked in step 7)
Mixed p95 14 to 16 ms (v3: 12), upload to published p50 680 to 750 ms (v3: 665), like to notification unchanged,
stress p95 worse (1,300 to 1,600 ms; v3: 1,229), memory +200 to +300 MiB. Risk: media-service may not fit 256 MiB.

### What is not done
No service-to-service authentication on gRPC (the internal network is trusted, as Kafka is); no image resizing beyond
today's thumbnail; no CDN.

## Alternatives considered
- **HTTP/REST between services** - rejected: no contract the compiler checks; v3 had to pin the JSON shape with tests.
- **The monolith forwards the upload (gRPC `Upload`)** - rejected: 10 MB photos would still pass through the monolith's
  memory and exceed gRPC's default 4 MB message size.
- **Keep the read-only Garage key in moderation-service** - rejected: two services would still depend on the storage
  layout, which is the debt this step exists to close.
- **Budget taken from the monolith only** (1.75 / 640) - rejected: it was at its CPU ceiling under stress, while
  moderation-service used 0.17 of its 0.5 CPUs.

## Consequences
- The feed now depends on a second service at request time; with media-service down it degrades to posts without
  images instead of failing.
- Ownership lives in two databases: the monolith's `posts` and media-service's `media_objects`, linked by the
  `post-uploaded` event (compared row by row in step 2).
  One photo belongs to one post, enforced in the monolith by a unique index on `posts.media_key` (V24);
  `media_objects.post_id` is one value per key and relies on it.
- The benchmark's upload scenario changes to two requests; "upload to published" is still measured from the first one.
