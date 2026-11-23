# Version scorecard

InstaKlon starts as a monolith (v0) and is split into microservices one service at a time (strangler fig). Every version
is measured with the same harness ([`bench/`](../../bench/README.md)):

- same machine and resource budget (the application gets 4 CPUs and 2 GiB in total, however many services it has),
- same seeded data and traffic,
- median of three runs.

Each version is documented the same way: a report (`vN-*.md`: prediction written before measuring, results, what got
better and worse), an interactive step-by-step explainer (`vN-*.explainer.html`, a single file to open in a browser)
with screenshots in the report, and the raw results under `bench/results/vN/`.

| | [v0](v0-monolith.md) monolith | [v1](v1-moderation-service.md) moderation ([explainer](v1-moderation-service.explainer.html)) | [v2](v2-api-gateway.md) gateway ([explainer](v2-api-gateway.explainer.html)) | [v3](v3-notification-service.md) notification ([explainer](v3-notification-service.explainer.html)) | v4 media | v5 identity + core |
|---|---:|---:|---:|---:|---:|---:|
| application services | 1 | 2 | 3 | 4 | | |
| p95 latency at 150 it/s | 10 ms | 9 ms | 10 ms | 12 ms | | |
| error rate at 150 it/s | 0.00% | 0.00% | 0.00% (0 responses with status 429) | 0.00% (0 responses with status 429) | | |
| p95 latency at 1,500 it/s | 19 ms | 717 ms | 878 ms | 1,229 ms | | |
| app CPU at 1,500 it/s | 2.9 / 4 cores | 3.25 / 3 cores (monolith, at its cap) | 2.78 / 2.75 (monolith) and 0.80 / 0.75 (gateway), both at their caps | 2.46 / 2.25 (monolith), 0.88 / 0.75 (gateway) and 0.49 / 0.5 (notification-service), all at their caps | | |
| upload to published, p50 / p95 | 440 / 662 ms | 665 / 1,060 ms | 673 / 1,062 ms | 665 / 1,061 ms | | |
| like to notification, p50 / p95 | 412 / 630 ms | 411 / 630 ms | 412 / 637 ms | 415 / 644 ms | | |
| memory, all containers | 1,806 MiB | 1,821 MiB | 2,272 MiB | 2,547 MiB | | |
| backend tests / line coverage | 262 / 92.1% | 315 / not re-measured | 436 (local run) / not re-measured | 487 (local run) / not re-measured | | |
| CI (test job) | 4 min 39 s | 5 min 06 s | not measured | 7 min 43 s (CI run on `3d15b5f`) | | |

What each step is expected to change:

- **v1, moderation-service:** upload to published, total memory. Measured: upload p50 +225 ms as predicted, memory about
  unchanged (not +300 to 500 MiB), and the split 3 + 1 CPU budget made the stress capacity much worse (see the
  [v1 report](v1-moderation-service.md)).
- **v2, API gateway (RS256 + JWKS):** every request passes the gateway, so request latency. Measured: p95 +1 ms,
  upload and notification unchanged, 0 rate-limit rejections, and as predicted worse stress capacity (p95 717 to 878 ms);
  memory was the miss (+419 MiB for the application containers, not +50 to +150). See the
  [v2 report](v2-api-gateway.md).
- **v3, notification-service:** like to notification. Measured: p50 415 ms as predicted (v2: 412), but p95 at expected load 12 ms (predicted about 10), stress p95 1,229 ms (worse than v2's 878, as predicted) and memory +275 MiB for all containers (predicted +150 to +250). notification-service fit its 256 MiB (no kill, no restart) but used all of it in every run. See the [v3 report](v3-notification-service.md).
- **v4, media-service (gRPC, circuit breaker):** upload, and behaviour when media is down.
- **v5, identity + core:** total memory, and the cost of copying user data between services.
