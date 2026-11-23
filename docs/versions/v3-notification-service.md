# v3: notification-service

| | |
|---|---|
| Version | `v3` |
| Date | 2026-11-23 |
| Services | 4 applications: api-gateway + monolith + moderation-service + notification-service (plus Postgres, Kafka, Redis, Garage, NSFW model) |
| Results | [`bench/results/v3/`](../../bench/results/v3/) |

v3 moves notifications out of the monolith into `services/notification-service`
([ADR-0013](../adr/0013-notification-service.md)). The measurement uses the same harness and traffic as
[v0](v0-monolith.md), [v1](v1-moderation-service.md) and [v2](v2-api-gateway.md). The application budget (4 CPUs, 2 GiB in
total) is now split four ways: monolith 2.25 CPUs / 896 MiB, api-gateway 0.75 CPUs / 384 MiB, moderation-service
0.5 CPUs / 512 MiB and notification-service 0.5 CPUs / 256 MiB.

## Prediction (written before measuring)

Committed before the measured runs, so the results can be held against it. A short smoke run of the updated harness
(about 20 seconds of traffic, one run) is done after this commit and before the measured runs, only to prove that all four
services start within their limits and that the new topics, database and route work; it is not a measurement, and this
table is not changed after it.

| metric | v2 | predicted for v3 | why |
|---|---:|---|---|
| like to notification p50 | 412 ms | **about 412 ms** | same path (outbox, Kafka, consumer); the 500 ms poll of the monolith's outbox relay dominates, and only the process that runs the consumer changes |
| mixed latency p95 at 150 it/s | 10 ms | **about 10 ms** | the notification list is read through the gateway from another service instead of the monolith; the benchmark's mix reads it only in the polling scenario, which is not part of the latency numbers |
| stress p95 (1,500 it/s) | 878 ms | **worse than 878 ms** | the monolith loses another 0.5 CPU (2.75 to 2.25) and was already the bottleneck at its cap; notification-service takes work off it, but not 0.5 CPU worth |
| memory, all containers | 2,272 MiB | **+150 to +250 MiB** | one more JVM with JPA, Kafka and the web stack, partly offset by the monolith's lower heap ceiling (864 to 672 MiB) |

Risk, not a number: notification-service may not fit in 256 MiB. moderation-service already sat at 510 of 512 MiB in v2.
If notification-service is killed for running out of memory or restarts during a run, the measurement stops and the limit
is not raised without a decision.
