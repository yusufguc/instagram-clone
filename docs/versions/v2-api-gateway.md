# v2: API gateway

| | |
|---|---|
| Version | `v2` |
| Measured commit | `PENDING` |
| Date | `PENDING` |
| Services | 3 applications: api-gateway + monolith + moderation-service (plus Postgres, Kafka, Redis, Garage, NSFW model) |
| Results | [`bench/results/v2/`](../../bench/results/v2/) |

v2 puts one entry point in front of the services ([ADR-0009](../adr/0009-api-gateway.md)): a Spring Cloud Gateway on
:8080 that answers CORS, checks access tokens against the monolith's public keys (RS256 + JWKS,
[ADR-0010](../adr/0010-rs256-access-tokens-and-jwks.md)), limits requests per user in Redis and starts the trace
([ADR-0011](../adr/0011-edge-authentication-and-rate-limit.md)), and routes the admin review queue to
moderation-service ([ADR-0012](../adr/0012-admin-review-in-moderation-service.md)). The measurement uses the same
harness and traffic as [v0](v0-monolith.md) and [v1](v1-moderation-service.md); every request of the load test now
passes the gateway. The application budget (4 CPUs, 2 GiB in total) is split into monolith 2.75 CPUs / 1152 MiB,
api-gateway 0.75 CPUs / 384 MiB and moderation-service 0.5 CPUs / 512 MiB.

## Prediction (written before measuring)

Committed before the measured runs, so the results can be held against it. For honesty about its limits: a 20-second
smoke run of the harness (not a measurement; its output was discarded) was run to check that the new load-test and
summary changes work. Nobody looked at latency numbers from it, but the pipeline is known to work, so call these
predictions informed rather than blind.

| metric | v1 | predicted for v2 | why |
|---|---:|---|---|
| mixed latency p95 at 150 it/s | 9 ms | **10 to 12 ms** | one more network hop and one more JVM on every request: the gateway parses the request, checks the token's signature (an RSA verification with a cached key), does one Redis call for the rate limit and forwards it; at 1 to 2 ms each that is the +1 to +3 ms |
| error rate | 0.00% | 0.00% | the rate-limit defaults sit above the busiest simulated user ([ADR-0011](../adr/0011-edge-authentication-and-rate-limit.md)); nothing else here can fail more often than before |
| 429 responses | n/a | **0** | same reason; a nonzero count would mean the limits are too low for the benchmark, which `RateLimitDefaultsTest` is meant to prevent |
| upload to published p50 | 665 ms | **about the same (650 to 700 ms)** | dominated by the two outbox relays polling every 500 ms and the model; the gateway adds a few ms to the upload request itself, and the polling requests are cheap |
| like to notification p50 | 411 ms | **about the same** | same: the wait is the relay's 500 ms poll and Kafka, not the HTTP request |
| stress p95 (1,500 it/s) | 717 ms | **worse than 717 ms** | the budget is the same 4 CPUs, but the gateway now takes 0.75 CPU of it and does work for every request, and the monolith falls from 3 to 2.75 CPUs; v1's monolith was already at its cap |
| memory, all containers | 1,821 MiB | **roughly similar, a bit higher (+50 to +150 MiB)** | a third JVM, but the total application budget is the same and the monolith's heap ceiling drops from 1.1 GiB to 864 MiB, so it may hold less garbage |

Also expected, as risks rather than numbers: the gateway's 384 MiB limit and 0.75 CPU are small for a reactive JVM at
1,500 requests per second and may become the first bottleneck in the stress run; tracing's cost (traced run) should be
about as small as in v1.

## Results

`PENDING`
