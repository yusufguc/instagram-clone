# v1: moderation-service

| | |
|---|---|
| Version | `v1` |
| Measured commit | `PENDING` |
| Date | `PENDING` |
| Services | 2 applications: monolith + moderation-service (plus Postgres, Kafka, Redis, Garage, NSFW model) |
| Results | [`bench/results/v1/`](../../bench/results/v1/) |

v1 moves content moderation out of the monolith into `services/moderation-service` ([ADR-0007](../adr/0007-moderation-service.md)).
It has its own database, consumes `post-uploaded` from Kafka, asks the NSFW model, and publishes the verdict as
`post-moderated`; the monolith only applies the verdict. Distributed tracing came with it
([ADR-0008](../adr/0008-distributed-tracing.md)). The measurement uses the same harness and traffic as
[v0](v0-monolith.md); the application budget (4 CPUs, 2 GiB in total) is split into monolith 3 CPUs / 1.5 GiB and
moderation-service 1 CPU / 512 MiB.

## Prediction (written before measuring)

Committed before the measured runs, so the results can be held against it. For honesty about its limits: a 20-second
smoke run of the harness (not a measurement; its output was discarded) was looked at before this section was written. It
showed a working pipeline and nothing alarming, but it is a reason not to call these predictions fully blind.

| metric | v0 | predicted for v1 | why |
|---|---:|---|---|
| mixed latency p95 at 150 it/s | 10 ms | about the same (10 to 12 ms) | feed, like and comment stay in the monolith; CPU was never the limit in v0 (1.1 of 4 cores), so 3 cores instead of 4 should not show |
| error rate | 0.00% | 0.00% | |
| upload to published p50 | 440 ms | about **690 ms (+250 ms)** | one more outbox relay (moderation-service's own, polling every 500 ms, so 250 ms of waiting on average) and one more Kafka hop |
| like to notification p50 | 412 ms | about the same | notifications stay in the monolith |
| memory, all containers | 1,806 MiB | higher, about +300 to 500 MiB | a second JVM |

Also expected, as risks rather than numbers: at the stress peak the monolith has less CPU than in v0, so p95/p99 may
rise there; the 512 MiB limit of moderation-service is tight for a JVM with 75% heap.

## Results

`PENDING`
