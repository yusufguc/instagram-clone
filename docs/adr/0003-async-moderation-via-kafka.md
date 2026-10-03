# ADR-0003: Async moderation pipeline via Kafka

## Status
Accepted

## Date
2026-10-02

## Context
The nude-checker call is a slow, potentially unreliable external dependency
(a self-hosted ML model service — see ADR-0004). Calling it synchronously
inside the post-upload HTTP request would tie the request's latency and
availability to that dependency's.

## Decision
Post upload is decoupled from moderation:
1. Upload writes the image to MinIO and the post to PostgreSQL with
   `status = PENDING`, then publishes a `PostUploaded` event.
2. A moderation worker consumes the event, calls the NSFW model service,
   and publishes a `ModerationResult` event (`SAFE` / `FLAGGED` /
   `REJECTED`).
3. A consumer applies the result to the post's status
   (`PENDING → PUBLISHED | FLAGGED | REJECTED`) and triggers a
   notification when relevant.

Kafka is the event bus, reusing the same broker/tooling the Notification
module already needs, instead of introducing Redis Streams as a second
event-streaming system.

## Alternatives considered
- **Synchronous call during the upload request** — rejected: ties the
  availability and latency of post uploads directly to the NSFW service's;
  no backpressure/retry mechanism if the model is busy or down; doesn't
  scale under the project's peak load target (100-200 rps) since each
  request would hold a thread/connection open for the model call.
- **Redis Streams** — considered, since Redis is already used for
  trending/discover, but rejected to avoid running two separate
  event-streaming stacks when Kafka is already required for notifications.

## Consequences
Consumers must be idempotent (a worker crash mid-processing shouldn't
double-apply a moderation result). The `Post` entity needs an explicit
status state machine (`PENDING → PUBLISHED | FLAGGED | REJECTED`), and
`FLAGGED` posts need an admin review queue (see user story 10-11 in the
README) rather than an automatic outcome.

> Note (2026-10-03): "MinIO" above reflects this ADR's original context.
> The object store was later switched to Garage — see
> [ADR-0005](0005-garage-instead-of-minio.md) — the pipeline design here is
> unaffected, only the specific S3-compatible backend changed.
