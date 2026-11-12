# Version scorecard

InstaKlon starts as a monolith (v0) and is split into microservices one service at a time (strangler fig). Every version
is measured with the same harness ([`bench/`](../../bench/README.md)):

- same machine and resource budget (the application gets 4 CPUs and 2 GiB in total, however many services it has),
- same seeded data and traffic,
- median of three runs.

| | [v0](v0-monolith.md) monolith | v1 moderation | v2 gateway | v3 notification | v4 media | v5 identity + core |
|---|---:|---:|---:|---:|---:|---:|
| application services | 1 | | | | | |
| p95 latency at 150 it/s | 10 ms | | | | | |
| error rate at 150 it/s | 0.00% | | | | | |
| p95 latency at 1,500 it/s | 19 ms | | | | | |
| app CPU at 1,500 it/s | 2.9 / 4 cores | | | | | |
| upload to published, p50 / p95 | 440 / 662 ms | | | | | |
| like to notification, p50 / p95 | 412 / 630 ms | | | | | |
| memory, all containers | 1,806 MiB | | | | | |
| backend tests / line coverage | 262 / 92.1% | | | | | |
| CI (test job) | 4 min 39 s | | | | | |

What each step is expected to change:

- **v1, moderation-service:** upload to published, total memory.
- **v2, API gateway (RS256 + JWKS):** every request passes the gateway, so request latency.
- **v3, notification-service:** like to notification.
- **v4, media-service (gRPC, circuit breaker):** upload, and behaviour when media is down.
- **v5, identity + core:** total memory, and the cost of copying user data between services.
