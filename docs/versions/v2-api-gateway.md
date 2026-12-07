# v2: API gateway

| | |
|---|---|
| Version | `v2` |
| Measured commit | `2709765` (the measurement commits after it only add `bench/results/` and documents; no code changed) |
| Date | 2026-11-19 |
| Services | 3 applications: api-gateway + monolith + moderation-service (plus Postgres, Kafka, Redis, Garage, NSFW model) |
| Results | [`bench/results/v2/`](https://github.com/yusufguc/monolith-to-microservices/tree/main/bench/results/v2/) |

v2 puts one entry point in front of the services ([ADR-0009](../adr/0009-api-gateway.md)): a Spring Cloud Gateway on
:8080 that answers CORS, checks access tokens against the monolith's public keys (RS256 + JWKS,
[ADR-0010](../adr/0010-rs256-access-tokens-and-jwks.md)), limits requests per user in Redis and starts the trace
([ADR-0011](../adr/0011-edge-authentication-and-rate-limit.md)), and routes the admin review queue to
moderation-service ([ADR-0012](../adr/0012-admin-review-in-moderation-service.md)). The measurement uses the same
harness and traffic as [v0](v0-monolith.md) and [v1](v1-moderation-service.md); every request of the load test now
passes the gateway. The application budget (4 CPUs, 2 GiB in total) is split into monolith 2.75 CPUs / 1152 MiB,
api-gateway 0.75 CPUs / 384 MiB and moderation-service 0.5 CPUs / 512 MiB.

## Pull requests

| PR | What it did |
|---|---|
| [#63](https://github.com/yusufguc/monolith-to-microservices/pull/63) | The gateway skeleton: Spring Cloud Gateway on :8080, routes to the monolith (now :8082), CORS moved to the gateway, trusted forwarded headers ([ADR-0009](../adr/0009-api-gateway.md)) |
| [#64](https://github.com/yusufguc/monolith-to-microservices/pull/64) | RS256 access tokens and a JWKS endpoint in the monolith, key rotation ([ADR-0010](../adr/0010-rs256-access-tokens-and-jwks.md)) |
| [#65](https://github.com/yusufguc/monolith-to-microservices/pull/65) | Edge authentication against the JWKS, a per-user rate limit in Redis, tracing from the gateway ([ADR-0011](../adr/0011-edge-authentication-and-rate-limit.md)) |
| [#66](https://github.com/yusufguc/monolith-to-microservices/pull/66) | The admin review queue moves to moderation-service; the gateway routes it ([ADR-0012](../adr/0012-admin-review-in-moderation-service.md)) |
| this PR | The gateway answers 503 (service down or too slow) and 502 (unusable answer) instead of 500, the final budget split, the benchmark, this report and the explainer |

## Step-by-step explainer

[`v2-api-gateway.explainer.html`](https://yusufguc.github.io/monolith-to-microservices/versions/v2-api-gateway.explainer.html) follows one request through the gateway (CORS, token
check against the keys, rate limit bucket in Redis, trace, route), then the admin path through moderation-service and
Kafka, what happens when the monolith, the keys or Redis are down, and the benchmark, in 17 animated steps on one
diagram. It is a single self-contained file (English); download it or open it from a clone in any browser. `#8` at the
end of the address opens step 8.

## Prediction (written before measuring)

Committed before the measured runs, so the results can be held against it. For honesty about its limits: a 20-second
smoke run of the harness (not a measurement; its output was discarded) was run to check that the new load-test and
summary changes work. The table below was drafted while that run was still going, and not changed afterwards, but its
summary was read before the table was committed. It showed 1,488 MiB for the three application containers
(moderation-service already at 510 of 512 MiB), which is not in line with the memory prediction below: that row should
have been revised and was not. So call these predictions informed, not blind, and the memory row in particular not
independent of what had been seen.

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

## Architecture

```mermaid
flowchart LR
  U["Browser<br/>React SPA"] -->|":8080"| GW
  subgraph GW["api-gateway (0.75 CPUs, 384 MiB)"]
    direction TB
    G1["trace starts, CORS"]
    G2["token check (RS256, cached JWKS)"]
    G3["rate limit (bucket per user)"]
    G4["route"]
  end
  subgraph APP["InstaKlon monolith (2.75 CPUs, 1152 MiB)"]
    direction TB
    A1["token check again, JWKS endpoint"]
    A2["user, post, media, feed, engagement"]
    A3["notification, outbox relay"]
    A4["apply verdicts and review decisions"]
  end
  subgraph MOD["moderation-service (0.5 CPUs, 512 MiB)"]
    direction TB
    M1["post-uploaded consumer"]
    M2["admin review queue"]
    M3["outbox relay"]
  end
  GW -->|"/api/**"| APP
  GW -->|"/api/admin/moderation/**"| MOD
  G3 --> R[("Redis db 1")]
  G2 -.->|"JWKS, cached"| A1
  APP --> PG[("PostgreSQL<br/>instaklon")]
  MOD --> PG2[("PostgreSQL<br/>moderation")]
  A3 -.->|"post-uploaded, notifications"| K{{"Kafka"}}
  K -.->|"post-uploaded"| M1
  M3 -.->|"post-moderated, post-reviewed"| K
  K -.->|"post-moderated, post-reviewed, notifications"| A4
```

Every browser request now crosses one more process. The services still check the token themselves: the gateway is not
trusted to be the only way in.

## Quality

| | v0 | v1 | v2 |
|---|---:|---:|---:|
| Backend tests | 262, 0 failures | 315, 0 failures (CI) | **436, 0 failures (local `./mvnw -B test`)** |
| Frontend tests | n/a | n/a | **323, 0 failures (vitest, 27 files)** |
| CI `test` job | 4 min 39 s | 5 min 06 s | not measured (needs a CI run of this branch) |
| Backend coverage | 92.1% lines | not re-measured | not re-measured |

The 436 backend tests are the sum over the five modules: events 12, outbox 24, monolith 302, moderation-service 40,
api-gateway 58 (53 before this PR; the five new ones are `UpstreamDownTest` and `UpstreamMisbehavingTest`, written first and
seen failing: 5 of 5 gave 500 or 504 before the handler). They ran locally on the benchmark laptop in 3 min 14 s, not in
CI, with Garage running as CI does. Lint (`oxlint --deny-warnings`) is clean. The CI `test` job time and coverage were not
re-measured for v2.

## Load test

Same harness, data and traffic as v0 and v1 ([`bench/README.md`](https://github.com/yusufguc/monolith-to-microservices/blob/main/bench/README.md)). Differences in the setup, all
intended: the 4 CPUs / 2 GiB application budget is now split three ways (monolith 2.75 CPUs / 1152 MiB, api-gateway 0.75 /
384 MiB, moderation-service 0.5 / 512 MiB), k6 talks to the gateway on :8080 and the gateway to the monolith, and the
harness restarts all three application containers before every run (see the end of this report). Machine: the same MacBook
(M4, Docker VM 10 CPUs / 7.6 GiB), on battery power with Low Power Mode off, k6 v2.3.0. Results:
`bench/results/v2/20261119-1112-2709765` (3 runs), `...-stress` (1 run), `...-traced` (1 run).

### Results: expected load (peak 150 iterations/s)

| metric | v0 median | v1 median | v2 median | v2 run 1 | run 2 | run 3 |
|---|---:|---:|---:|---:|---:|---:|
| latency p50 / p95 / p99 (ms) | 3 / 10 / 15 | 3 / 9 / 14 | **3 / 10 / 18** | 3 / 10 / 17 | 3 / 10 / 18 | 3 / 11 / 19 |
| error rate | 0.00% | 0.00% | **0.00%** | 0.00% | 0.00% | 0.00% |
| 429 responses (rate limit) | n/a | n/a | **0** | 0 | 0 | 0 |
| requests (mixed) | 17,440 | 17,426 | 17,468 | 17,441 | 17,468 | 17,479 |
| upload to published p50 / p95 (ms) | 440 / 662 | 665 / 1,060 | **673 / 1,062** | 673 / 1,070 | 670 / 1,062 | 680 / 1,058 |
| like to notification p50 / p95 (ms) | 412 / 630 | 411 / 630 | **412 / 637** | 411 / 637 | 412 / 637 | 412 / 640 |
| pipeline timeouts | 0 | 0 | **0** | 0 | 0 | 0 |
| application memory, max, summed (MiB) | 1,115 | 1,085 | **1,504** | 1,502 | 1,505 | 1,504 |
| gateway / monolith / moderation-service memory (MiB) | n/a / 1,115 / n/a | n/a / 631 / 452 | 337 / 660 / 510 | 335 / 658 / 511 | 337 / 666 / 503 | 339 / 660 / 510 |
| application CPU, max, summed (cores) | 1.1 | 1.1 | **1.3** | 1.2 | 1.7 | 1.3 |
| gateway / monolith / moderation-service CPU (cores) | n/a / 1.1 / n/a | n/a / 1.1 / 0.14 | 0.46 / 1.03 / 0.14 | 0.46 / 0.98 / 0.14 | 0.68 / 1.03 / 0.14 | 0.39 / 1.04 / 0.14 |
| all containers memory, max (MiB) | 1,806 | 1,821 | **2,272** | 2,233 | 2,274 | 2,272 |
| requests waiting for a DB connection, max | 0 | 0 | **0** | 0 | 0 | 0 |
| outbox backlog, max (monolith / moderation-service) | 27 / n/a | 43 / 3 | 73 / 4 | 79 / 4 | 18 / 5 | 73 / 2 |

The summed CPU and memory columns add the containers' values of the same `docker stats` sample (the busiest sample of
the run), so they are comparable with v0's single container. Latency is the `mixed` scenario only, and it is measured
by k6 at the browser's side of the gateway, so the gateway's hop is inside every number.

### Results: stress (peak 1,500 iterations/s, one run)

| metric | v0 | v1 | v2 |
|---|---:|---:|---:|
| requests (mixed) | 157,223 | 119,167 | 101,879 |
| error rate | 0.00% | 0.00% | 0.00% |
| 429 responses | n/a | n/a | 0 |
| latency p50 / p95 / p99 (ms) | 2 / 19 / 38 | 364 / 717 / 864 | **465 / 878 / 1,091** |
| upload to published p50 / p95 (ms) | 450 / 673 | 869 / 1,991 | 876 / 1,987 |
| like to notification p50 / p95 (ms) | 420 / 638 | 427 / 23,684 (69 timeouts) | 578 / 1,676 (0 timeouts) |
| monolith CPU, max | 2.9 of 4 cores | 3.25 of 3 cores | **2.78 of 2.75 cores (at its cap)** |
| gateway CPU, max | n/a | n/a | **0.80 of 0.75 cores (at its cap)** |
| moderation-service CPU, max | n/a | 0.14 of 1 core | 0.16 of 0.5 core |
| application memory, max (MiB) | 1,080 | 1,302 | 1,704 (gateway 376, monolith 825, moderation-service 507) |
| requests waiting for a DB connection, max | 0 | 94 | 77 |
| outbox backlog, max (monolith) | 201 | 164 | 166 |
| iterations k6 dropped (could not start in time) | 126 of 137,395 | 33,149 of 137,522 | **47,953 of 137,521** |

The stress run is for finding the limit, not for comparison, and it is one run. k6 exited with 99 (a latency threshold
failed), which is recorded, not hidden. The gateway never answered 429 and never answered an error: nothing here
failed, it only got slow.

### Cost of tracing (one run, `--traced`: sampling 1.0, Jaeger running)

| metric (expected load) | untraced, median of 3 | traced, 1 run |
|---|---:|---:|
| latency p50 / p95 / p99 (ms) | 3 / 10 / 18 | 3 / 10 / 18 |
| upload to published p50 / p95 (ms) | 673 / 1,062 | 669 / 1,062 |
| like to notification p50 / p95 (ms) | 412 / 637 | 413 / 637 |
| application memory, max, summed (MiB) | 1,504 | 1,536 (+32: gateway +12, monolith +17, moderation-service +2) |
| application CPU, max, summed (cores) | 1.3 | 1.1 (the maximum of one sample; not a saving) |
| Jaeger memory, outside the app budget (MiB) | n/a | 512 (at its limit; v1: 437) |
| Jaeger CPU, max (cores) | n/a | 0.45 (v1: 0.01) |

At this load tracing is again not visible in latency. It costs about 30 MiB across the three services, and Jaeger,
which now receives spans from three services, used its whole 512 MiB and about half a core (v1: 437 MiB and nearly no
CPU). One run at 150 iterations/s, where CPU was never the limit: it says nothing about tracing under stress, and Jaeger
being at its memory limit means it may have dropped data. Treat it as "no visible cost to the request here".

### Prediction against result

| prediction | result | verdict |
|---|---|---|
| p95 at 150 it/s 10 to 12 ms (v1: 9) | 10 ms (runs 10, 10, 11) | hit, at the low end; the hop plus the 0.25 CPU the monolith gave up cost +1 ms at p95, +4 ms at p99 |
| error rate 0.00% | 0.00% | hit |
| 429 responses 0 | 0, in all five measured runs (setup included) | hit |
| upload to published p50 about the same (650 to 700) | 673 (v1: 665) | hit |
| like to notification p50 about the same | 412 (v1: 411) | hit |
| stress p95 worse than 717 ms | 878 ms, 35% of iterations dropped (v1: 24%) | hit (direction); I expected the monolith to be the limit and said the gateway's 0.75 CPU "may become the first bottleneck": both were at their caps |
| total memory roughly similar, +50 to +150 MiB | all containers 2,272 vs 1,821 MiB (**+451**); application containers 1,504 vs 1,085 (**+419**) | **miss, by a factor of three** |

Likely causes of the memory miss (hypotheses, not verified):

- **The gateway is a whole JVM.** It peaked at 337 of 384 MiB with no work to speak of (0.46 core): Netty, the Spring
  Security and OAuth stack and the Redis client cost more resident memory than I assumed. This alone is most of the
  difference.
- **moderation-service grew by about 58 MiB** (452 to 510 of 512 MiB) since v1, which fits the admin review queue
  arriving in it (Spring MVC security, the resource-server stack, JDBC queries): it is now within 2 MiB of its limit.
- **The monolith did not shrink.** I predicted it would hold less garbage under a lower heap ceiling (864 MiB instead of
  1.1 GiB); it went from 631 to 660 MiB. The container figure includes everything the JVM maps, not only heap, and heap
  in use is 109 MiB, so the heap ceiling was not what decided it.

Two more findings the prediction did not cover:

- **Stress is limited by two caps at once.** The gateway used 0.80 of its 0.75 cores and the monolith 2.78 of 2.75, so
  the budget split, not one slow component, sets the capacity: the 4 CPUs are spent on two JVMs that are both at their
  caps. moderation-service used 0.16 of its 0.5 core and nobody can borrow the rest, as in v1. Whether the gateway's
  0.75 CPU is the right share was not tested; another split could move the result either way.
- **Fewer timeouts than v1 in stress.** like to notification had 69 timeouts in v1 and none in v2 (p95 1,676 vs 23,684
  ms). I did not predict this and do not know why; the gateway shedding load in front of the monolith is a possible
  explanation (fewer requests reached it: 101,879 vs 119,167), not tested.

## What got better and what got worse

Better:

- One place for CORS, token checks and request limits: the monolith no longer configures CORS, the two services check
  the same RS256 token against the monolith's published keys, and a flood of bad tokens is answered at the edge without
  reaching a service.
- The admin review queue lives with the verdicts it is about (moderation-service owns the data, the monolith applies the
  decision from `post-reviewed`), and the browser's URLs did not change.
- Expected-load latency, errors and both pipelines are within a millisecond or 10 ms of v1: 3 / 10 / 18 ms, 0 errors, 0
  rate-limit rejections.
- When a service is down the browser now gets a readable 503 or 502 with the same JSON shape as a 429 and CORS headers,
  not a bare 500.
- Keys are cached and the gateway keeps working while the monolith's key endpoint is down; Redis down means requests pass.

Worse:

- Memory: +419 MiB over v1 for the application containers, the gateway being 337 of 384 MiB and moderation-service 510 of
  512 MiB. Both limits are now tight.
- Stress capacity went down again: p95 717 to 878 ms and 35% instead of 24% of iterations dropped. Splitting a fixed
  4-CPU budget three ways costs peak capacity, as in v1.
- One more thing to run, monitor and keep in step: a second Spring Boot version (4.0.9 in the gateway until Spring Cloud
  supports 4.1) and a public-path list in the gateway that must match the monolith's.
- p99 at expected load went from 14 to 18 ms (p95: 9 to 10).

## Open issues

- **Memory limits.** moderation-service is 2 MiB from its limit (510 of 512) and the gateway at 88% (337 of 384); every measured run completed with 0 errors and 0 pipeline timeouts, and after the last run (traced) all three
  containers showed `OOMKilled=false` and no restarts (the containers of earlier runs were replaced, so that was not
  checked for them), but there is no headroom for a traffic burst or a new feature. Decide whether to raise them (and the total budget) or to cut
  heap.
- **The budget split under stress** is a guess that was not tuned: moderation-service has 0.34 core it does not use
  while the gateway and monolith are capped.
- **The admin path is not measured**: the benchmark sends no admin traffic, so ADR-0012's change (and the route to
  moderation-service) is covered by tests, not by the numbers.
- **The gateway's own cost is not isolated.** The harness cannot split the +1 ms p95 into the hop, the token check, the
  Redis call and the monolith's 0.25 lost CPU; a run with the gateway's filters off was not done.
- **Jaeger hit its 512 MiB limit** with three services sending spans; a longer traced run would need a larger limit or
  sampling below 1.0.
- **CI time for this version** has not been measured.
- **The gateway after a monolith restart.** In the first v2 attempt the gateway, left running while the monolith
  container was replaced, answered 503 (connection refused) to the next run's warm-up. The harness now restarts the
  gateway too, which hides the question rather than answering it: whether the gateway kept a stale address or pooled
  connection, or simply sent traffic before the new monolith was ready, was not investigated. Outside the benchmark a
  monolith restart behind a running gateway is normal, so this needs a test (restart the monolith, keep the gateway,
  expect 200 once the monolith is healthy).
- The gateway still has no HTTP-level timeouts beyond the connect (2 s) and response (30 s) timeouts, and answers 503 for
  a response timeout even though 504 would be the textbook status; it was chosen so that the frontend and monitoring see
  one status for "the service cannot answer right now".

## Limits of these numbers

- One laptop, no network between client and server; load generator and system under test share the machine.
- Power: this run was on battery with Low Power Mode off (recorded in `meta.json`), like v1.
- Stress, and the traced run, are single runs. The 3-run median is only for the expected-load table.
- The small data set (100 posts, 50 users) and one partition per topic, as in v0.
- **A discarded attempt.** The first v2 attempt (commit `06a8139`) finished run 1 (p95 10 ms, 0 errors, 0 rate-limit
  responses) and then aborted in the warm-up of run 2: the gateway had not been restarted with the monolith and answered
  503 (connection refused) to registrations. This was a harness bug (fixed in `2709765`: every run now restarts the
  gateway, monolith and moderation-service).
  The whole attempt, run 1 included, was discarded and all three measurements were redone from the start on the fixed
  harness. Its files are not committed. A 20-second smoke run of the new `429 responses` line was also discarded.
- The prediction was committed before the measured runs but not blind: see the note in its section.
