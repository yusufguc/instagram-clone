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
- Ownership lives in two databases until step 6: the monolith's `posts` and media-service's `media_objects`, compared
  row by row in step 2.
  One photo belongs to one post, enforced in the monolith by a unique index on `posts.media_key` (V24);
  `media_objects.post_id` is one value per key and relies on it.
- The benchmark's upload scenario changes to two requests; "upload to published" is still measured from the first one.
