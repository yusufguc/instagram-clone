# Version scorecard

InstaKlon starts as a monolith (v0) and is split into microservices one service at a time (strangler fig). Every version
is measured with the same harness ([`bench/`](https://github.com/yusufguc/monolith-to-microservices/blob/main/bench/README.md)):

- same machine and resource budget (the application gets 4 CPUs in total, however many services it has, and 2 GiB of memory for v0 to v3 and 3 GiB for v4 and v5, see [ADR-0016](../adr/0016-memory-budget-3-gib.md)),
- same seeded data and traffic,
- median of three runs.

Each version is documented the same way: a report (`vN-*.md`: prediction written before measuring, results, what got
better and worse), an interactive step-by-step explainer (`vN-*.explainer.html`, a single file to open in a browser)
with screenshots in the report, and the raw results under `bench/results/vN/`.

| | [v0](v0-monolith.md) monolith | [v1](v1-moderation-service.md) moderation ([explainer](https://yusufguc.github.io/monolith-to-microservices/versions/v1-moderation-service.explainer.html)) | [v2](v2-api-gateway.md) gateway ([explainer](https://yusufguc.github.io/monolith-to-microservices/versions/v2-api-gateway.explainer.html)) | [v3](v3-notification-service.md) notification ([explainer](https://yusufguc.github.io/monolith-to-microservices/versions/v3-notification-service.explainer.html)) | [v4](v4-media-service.md) media ([explainer](https://yusufguc.github.io/monolith-to-microservices/versions/v4-media-service.explainer.html)) | [v5](v5-identity-service.md) identity + core ([explainer](https://yusufguc.github.io/monolith-to-microservices/versions/v5-identity-service.explainer.html)) |
|---|---:|---:|---:|---:|---:|---:|
| application services | 1 | 2 | 3 | 4 | 5 | 6 |
| p95 latency at 150 it/s | 10 ms | 9 ms | 10 ms | 12 ms | 11 ms | 16 ms |
| error rate at 150 it/s | 0.00% | 0.00% | 0.00% (0 responses with status 429) | 0.00% (0 responses with status 429) | 0.00% (0 responses with status 429) | 0.00% (0 responses with status 429) |
| p95 latency at 1,500 it/s | 19 ms | 717 ms | 878 ms | 1,229 ms | 912 ms | 899 ms |
| app CPU at 1,500 it/s | 2.9 / 4 cores | 3.25 / 3 cores (monolith, at its cap) | 2.78 / 2.75 (monolith) and 0.80 / 0.75 (gateway), both at their caps | 2.46 / 2.25 (monolith), 0.88 / 0.75 (gateway) and 0.49 / 0.5 (notification-service), all at their caps | 1.68 / 2.0 (monolith, not at its cap), 0.81 / 0.75 (gateway) and 0.50 / 0.5 (media-service), 0.51 / 0.5 (notification-service), the last three at their caps | 1.84 / 1.75 (core-service), 0.80 / 0.75 (gateway), 0.51 / 0.5 (media-service) and 0.26 / 0.25 (identity-service), all at or just over their caps |
| upload to published, p50 / p95 | 440 / 662 ms | 665 / 1,060 ms | 673 / 1,062 ms | 665 / 1,061 ms | 673 / 1,078 ms | 835 / 1,092 ms |
| like to notification, p50 / p95 | 412 / 630 ms | 411 / 630 ms | 412 / 637 ms | 415 / 644 ms | 415 / 639 ms | 417 / 640 ms |
| memory, all containers | 1,806 MiB | 1,821 MiB | 2,272 MiB | 2,547 MiB | 3,341 MiB (swap off, 3 GiB budget; not comparable with v0 to v3, which had swap on) | 3,586 MiB (swap off, 3 GiB budget, as in v4) |
| backend tests / line coverage | 262 / 92.1% | 315 / not re-measured² | 436 (local run) / not re-measured² | 487 (local run) / not re-measured² | 600 (local run) / not re-measured² | 699 (local run) / not re-measured² |
| CI (test job) | 4 min 39 s | 5 min 06 s | not measured¹ | 7 min 43 s (CI run on `3d15b5f`) | 8 min 45 s (CI run 46921669785) | 11 min 0 s (CI run 47359639223) |

¹ *Not measured*: v2's tests ran locally and no CI run of that step was timed, so there is no number to show instead of a guess.

² *Not re-measured*: line coverage was measured once, for v0, and not repeated for the later versions, so no coverage number is shown for them.

What each step is expected to change:

- **v1, moderation-service:** upload to published, total memory. Measured: upload p50 +225 ms as predicted, memory about
  unchanged (not +300 to 500 MiB), and the split 3 + 1 CPU budget made the stress capacity much worse (see the
  [v1 report](v1-moderation-service.md)).
- **v2, API gateway (RS256 + JWKS):** every request passes the gateway, so request latency. Measured: p95 +1 ms,
  upload and notification unchanged, 0 rate-limit rejections, and as predicted worse stress capacity (p95 717 to 878 ms);
  memory was the miss (+419 MiB for the application containers, not +50 to +150). See the
  [v2 report](v2-api-gateway.md).
- **v3, notification-service:** like to notification. Measured: p50 415 ms as predicted (v2: 412), but p95 at expected load 12 ms (predicted about 10), stress p95 1,229 ms (worse than v2's 878, as predicted) and memory +275 MiB for all containers (predicted +150 to +250). notification-service fit its 256 MiB (no kill, no restart) but used all of it in every run. See the [v3 report](v3-notification-service.md).
- **v4, media-service (gRPC, circuit breaker):** upload, and behaviour when media is down. Measured: three of five predictions missed, two of them by being better (mixed p95 11 ms, predicted 14 to 16; stress p95 912 ms, predicted 1,300 to 1,600, with 37% of iterations dropped against 45%) and upload to published p50 673 ms, 7 ms below the predicted 680 to 750; like to notification p50 415 ms unchanged, as predicted. Memory cannot be compared: v0 to v3 had swap on and 2 GiB, v4 swap off and 3 GiB (+135 MiB for the application containers). The risk that media-service would not fit 256 MiB came true (budget now 3 GiB). With media-service stopped for about 70 s the mixed error rate stayed 0.00%, the feed answered without images, posting failed closed with 503 and nothing was lost; the images took about a minute longer to come back. See the [v4 report](v4-media-service.md).
- **v5, identity + core:** total memory, and the cost of copying user data between services. Measured: two of seven predictions missed on the wrong side (mixed p95 16 ms, predicted 11 to 13; upload to published p50 835 ms against 673, predicted unchanged; the cause of neither is known), three came out better than predicted (stress p95 899 ms, predicted 900 to 1,100; memory +245 MiB for all containers, predicted +300 to +400; registration to visible in core-service p50 166 ms, predicted 300 to 700, an upper bound) and two were met (like to notification p50 417 ms, unchanged; the switch outage of at most 30 s with nobody signed out, measured in the step 4b rehearsal as 10.8 s and 0 refreshes answered 401). With identity-service stopped for 60 s the k6 error rate stayed 0.00% and requests with an existing token kept answering 200, while sign-in and refresh answered 503; the 401 on refresh after the restart is a defect of the probe, not signed-out users. See the [v5 report](v5-identity-service.md).
