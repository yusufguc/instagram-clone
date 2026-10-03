# ADR-0005: Garage instead of MinIO for object storage

## Status
Accepted

## Date
2026-10-03

## Context
The project overview and ADR-0003 assumed MinIO for object storage (photo
originals + thumbnails). When implementing the Media module, MinIO's
Docker images and binaries turned out to no longer be freely distributable
for the community edition: `docker pull minio/minio` and `quay.io/minio/minio`
both require authentication, and MinIO's direct binary download endpoint
returns HTTP 410 Gone. This is a real, external distribution change, not a
reconsideration of the original design.

## Decision
Use [Garage](https://garagehq.deuxfleurs.fr/) instead — an open-source,
actively maintained, S3-compatible object store with freely pullable Docker
images (`dxflrs/garage`). The application code is unaffected: it talks to
object storage through the generic `io.minio:minio` Java client, which
speaks the S3 API protocol and works against any S3-compatible backend,
Garage included. Only the local dev infrastructure (docker-compose service,
bootstrap script) changed.

Garage requires a small one-time cluster bootstrap even for a single node
(layout assignment, bucket creation, access key import) that MinIO didn't;
this is automated in `scripts/setup-garage.sh`, called from `scripts/setup.sh`,
and is idempotent.

## Alternatives considered
- **LocalStack** — emulates AWS services including S3; well-known and
  actively maintained, but heavier than needed for just object storage and
  pulls in a much larger surface area for a single-purpose need here.
- **Stay on MinIO via `docker login`** — would require the user to create
  and authenticate a Docker Hub account just to run `docker compose up`,
  a worse local-dev experience than a freely-pullable alternative, for a
  project whose actual code doesn't depend on MinIO specifically anyway.

## Consequences
Local setup now depends on `scripts/setup-garage.sh` running successfully
(layout + bucket + key bootstrap) before the app can store media; this is
folded into `scripts/setup.sh` so `./scripts/setup.sh` alone is still
sufficient. If Garage's own free distribution ever changes similarly, the
same swap pattern applies again with minimal code impact, since the app
only depends on the generic S3 API, not a specific vendor.
