# v1: moderation-service

| | |
|---|---|
| Version | `v1` |
| Measured commit | `c0971ec` (code identical to `66e27b5`; the commits in between only change `bench/` and docs) |
| Date | 2026-11-17 |
| Services | 2 applications: monolith + moderation-service (plus Postgres, Kafka, Redis, Garage, NSFW model) |
| Results | [`bench/results/v1/`](https://github.com/yusufguc/monolith-to-microservices/tree/main/bench/results/v1/) |

v1 moves content moderation out of the monolith into `services/moderation-service` ([ADR-0007](../adr/0007-extract-moderation-service.md)).
It has its own database, consumes `post-uploaded` from Kafka, asks the NSFW model, and publishes the verdict as
`post-moderated`; the monolith only applies the verdict. Distributed tracing came with it
([ADR-0008](../adr/0008-distributed-tracing.md)). The measurement uses the same harness and traffic as
[v0](v0-monolith.md); the application budget (4 CPUs, 2 GiB in total) is split into monolith 3 CPUs / 1.5 GiB and
moderation-service 1 CPU / 512 MiB.

## Pull requests

| PR | What it did |
|---|---|
| [#56](https://github.com/yusufguc/monolith-to-microservices/pull/56) | Multi-module Maven build; the application moves to `services/monolith` with no code change |
| [#57](https://github.com/yusufguc/monolith-to-microservices/pull/57) | `libs/events`: event contracts and logical type names on the wire ([ADR-0006](../adr/0006-shared-libraries-hold-contracts.md)) |
| [#58](https://github.com/yusufguc/monolith-to-microservices/pull/58) | `libs/outbox`: the transactional outbox as a shared library, one table per service |
| [#59](https://github.com/yusufguc/monolith-to-microservices/pull/59) | moderation-service with its own database; the monolith only applies verdicts ([ADR-0007](../adr/0007-extract-moderation-service.md)) |
| [#60](https://github.com/yusufguc/monolith-to-microservices/pull/60) | Distributed tracing with OpenTelemetry and Jaeger, trace context carried through the outbox ([ADR-0008](../adr/0008-distributed-tracing.md)) |
| [#61](https://github.com/yusufguc/monolith-to-microservices/pull/61) | Benchmark with the split budget, this report, the explainer |

## Step-by-step explainer

[`v1-moderation-service.explainer.html`](https://yusufguc.github.io/monolith-to-microservices/versions/v1-moderation-service.explainer.html) walks through v1 in 18 animated steps on
one diagram: the journey of one upload, what happens when something breaks, and what the benchmark measured. It is a
single self-contained file (English and Turkish); download it or open it from a clone in any browser. `#en-8` or `#tr-8`
at the end of the address opens a given step in a given language. Selected steps:

| | |
|---|---|
| ![Step 3: the monolith's outbox relay polls every 500 ms](img/v1-step-3.png) | ![Step 6: moderation-service's own relay, a second wait](img/v1-step-6.png) |
| **Step 3.** The row waits until the monolith's outbox relay polls (every 500 ms). | **Step 6.** moderation-service has its own relay: a second wait that v0 did not have. |
| ![Step 8: one upload as one trace](img/v1-step-8.png) | ![Step 10: a duplicate message changes nothing](img/v1-step-10.png) |
| **Step 8.** One real upload as one trace across both services (Jaeger). | **Step 10.** A duplicate delivery: no second model call, `status='PENDING'` makes it a no-op. |
| ![Step 15: expected load](img/v1-step-15.png) | ![Step 16: upload to published](img/v1-step-16.png) |
| **Step 15.** Expected load: the monolith uses about 1.1 of its 3 cores; latency unchanged. | **Step 16.** Upload to published: +225 ms at the median, +398 ms at p95. |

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

## Architecture

```mermaid
flowchart LR
  U["Browser<br/>React SPA"] -->|REST /api| APP
  subgraph APP["InstaKlon monolith (3 CPUs, 1.5 GiB)"]
    direction TB
    A1["user, auth, rate limit"]
    A2["post, media"]
    A3["follow, engagement, feed, profile"]
    A4["notification"]
    A5["apply moderation verdict"]
    A6["outbox relay"]
  end
  subgraph MOD["moderation-service (1 CPU, 512 MiB)"]
    direction TB
    M1["post-uploaded consumer"]
    M2["outbox relay"]
  end
  APP --> PG[("PostgreSQL<br/>instaklon")]
  MOD --> PG2[("PostgreSQL<br/>moderation")]
  APP --> R[("Redis")]
  APP --> G[("Garage S3")]
  MOD -->|read-only key| G
  M1 -->|HTTP| N["NudeNet model"]
  A6 -.->|post-uploaded, notifications| K{{"Kafka"}}
  K -.->|post-uploaded| M1
  M2 -.->|post-moderated| K
  K -.->|post-moderated, notifications| APP
```

The upload path now crosses two outbox relays and two Kafka topics (`post-uploaded`, then `post-moderated`) instead of
one of each. Everything else in the monolith is unchanged.

## Quality

| | v0 | v1 |
|---|---:|---:|
| Backend tests | 262, 0 failures | **315**, 0 failures (CI) |
| CI `test` job | 4 min 39 s | **5 min 06 s** (main `66e27b5`; 5 min 13 s on PR #60) |
| Backend coverage | 92.1% lines | not re-measured for v1 |

Why the `test` job is about 30 s slower (read from the CI logs of `66e27b5`, hypothesis only where marked): the job now
builds five Maven modules one after the other. `instaklon-events` and `instaklon-outbox` add about 20 s before the
monolith starts; the monolith's own tests got faster (3 min 18 s, the moderation tests moved out) but
`instaklon-moderation-service` adds 1 min 8 s: a `ModerationServiceIntegrationTest` with its own Postgres and Kafka
containers (28 s) and `RealNsfwCheckerHttpTest`, which builds the NSFW model's Docker image inside the test (37 s for two
tests). The step time had already grown from 234 s (v0) to 281 s when the outbox became a library (before
moderation-service existed) and did not move when tracing arrived (288 s to 291 s). So tracing is not the cause.

## Load test

Same harness, data and traffic as v0 ([`bench/README.md`](https://github.com/yusufguc/monolith-to-microservices/blob/main/bench/README.md)). Differences in the setup, all
intended: the 4 CPUs / 2 GiB application budget is split (monolith 3 CPUs / 1.5 GiB, moderation-service 1 CPU /
512 MiB), moderation-service has its own bench database, and Kafka topics and consumer groups are deleted before every
run. Machine: the same MacBook (M4, Docker VM 10 CPUs / 7.6 GiB), on battery power with Low Power Mode off, k6 v2.3.0.
Results: `bench/results/v1/20261117-1057-c0971ec` (3 runs), `...-stress` (1 run), `...-traced` (1 run).

### Results: expected load (peak 150 iterations/s)

| metric | v0 median | v1 median | v1 run 1 | run 2 | run 3 |
|---|---:|---:|---:|---:|---:|
| latency p50 / p95 / p99 (ms) | 3 / 10 / 15 | **3 / 9 / 14** | 3 / 9 / 14 | 3 / 9 / 14 | 3 / 9 / 14 |
| error rate | 0.00% | **0.00%** | 0.00% | 0.00% | 0.00% |
| requests (mixed) | 17,440 | 17,426 | 17,403 | 17,553 | 17,426 |
| upload to published p50 / p95 (ms) | 440 / 662 | **665 / 1,060** | 669 / 1,060 | 663 / 1,067 | 665 / 1,054 |
| like to notification p50 / p95 (ms) | 412 / 630 | **411 / 630** | 410 / 630 | 411 / 629 | 411 / 631 |
| pipeline timeouts | 0 | **0** | 0 | 0 | 0 |
| application memory, max, summed (MiB) | 1,115 | **1,085** | 1,085 | 1,077 | 1,107 |
| monolith / moderation-service memory (MiB) | 1,115 / n/a | 631 / 452 | 631 / 454 | 625 / 452 | 656 / 452 |
| application CPU, max, summed (cores) | 1.1 | **1.1** | 1.1 | 1.4 | 1.1 |
| monolith / moderation-service CPU (cores) | 1.1 / n/a | 1.1 / 0.14 | 1.1 / 0.13 | 1.4 / 0.16 | 1.1 / 0.14 |
| all containers memory, max (MiB) | 1,806 | **1,821** | 1,809 | 1,821 | 1,846 |
| requests waiting for a DB connection, max | 0 | **0** | 0 | 0 | 0 |
| outbox backlog, max (monolith / moderation-service) | 27 / n/a | 43 / 3 | 43 / 3 | 48 / 4 | 19 / 3 |

The summed CPU and memory columns add the two containers' values of the same `docker stats` sample (the busiest sample
of the run), so they are comparable with v0's single container. Latency is the `mixed` scenario only.

### Results: stress (peak 1,500 iterations/s, one run)

| metric | v0 | v1 |
|---|---:|---:|
| requests (mixed) | 157,223 | 119,167 |
| error rate | 0.00% | 0.00% |
| latency p50 / p95 / p99 (ms) | 2 / 19 / 38 | **364 / 717 / 864** |
| upload to published p50 / p95 (ms) | 450 / 673 | 869 / 1,991 |
| like to notification p50 / p95 (ms) | 420 / 638 | 427 / 23,684 (69 timeouts) |
| monolith CPU, max | 2.9 of 4 cores | **3.25 of 3 cores (at its limit)** |
| moderation-service CPU, max | n/a | 0.14 of 1 core |
| application memory, max (MiB) | 1,080 | 1,302 (monolith 849, moderation-service 454) |
| requests waiting for a DB connection, max | 0 | **94** |
| outbox backlog, max (monolith) | 201 | 164 |
| iterations k6 dropped (could not start in time) | 126 of 137,395 | **33,149 of 137,522** |

The stress run is for finding the limit, not for comparison, and it is one run. k6 exited with 99 (a latency threshold
failed), which is recorded, not hidden.

### Cost of tracing (one run, `--traced`: sampling 1.0, Jaeger running)

| metric (expected load) | untraced, median of 3 | traced, 1 run |
|---|---:|---:|
| latency p50 / p95 / p99 (ms) | 3 / 9 / 14 | 3 / 9 / 15 |
| upload to published p50 / p95 (ms) | 665 / 1,060 | 665 / 1,058 |
| like to notification p50 / p95 (ms) | 411 / 630 | 411 / 631 |
| application memory, max, summed (MiB) | 1,085 | 1,148 (+63) |
| application CPU, max, summed (cores) | 1.1 | 1.1 |
| Jaeger memory, outside the app budget (MiB) | n/a | 437 |

At this load tracing is not visible in latency; it costs about 60 MiB of memory in the two services and Jaeger itself
needs about 440 MiB (in-memory storage). This is a single run at 150 iterations/s, where CPU was never the limit, so it
says nothing about tracing under stress. Treat it as "no visible cost here", not as a measured overhead.

Note: `upload_to_published` is the client-side total (upload until the post leaves `PENDING`). The benchmark does not
measure how long each hop takes, so any split of the 665 ms between the two relays, Kafka and the model is not measured
here. Jaeger can show it for single uploads, but the traced run did not record per-hop numbers.

### Prediction against result

| prediction | result | verdict |
|---|---|---|
| p95 at 150 it/s about the same (10 to 12 ms) | 9 ms | hit (marginally better, within the noise of a 1 ms resolution) |
| error rate 0.00% | 0.00% | hit |
| upload to published p50 about 690 ms (+250) | 665 ms (+225) | hit, 25 ms lower than predicted |
| like to notification about the same | 411 vs 412 ms | hit |
| total memory higher by 300 to 500 MiB | 1,821 vs 1,806 MiB (+15) | **miss** |
| (risk) stress gets worse with 3 CPUs | p95 19 to 717 ms, 24% of iterations dropped | **miss in size**: it was named as a risk but not expected to be this large |

Likely causes (hypotheses, not verified):

- **Memory.** The two JVMs together (631 + 452 MiB) use less than v0's one (1,115 MiB). A likely reason is the heap
  ceiling: the v0 container allowed 1.5 GiB of heap and the JVM let it fill with garbage before collecting (v0 reported
  453 MiB of heap in use at the busiest moment, v1's monolith 115 MiB), while the monolith now has at most 1.1 GiB and
  no longer holds the moderation code. I did not test that. Note that moderation-service peaks at 452 of 512 MiB, so its
  limit is tight.
- **Upload p95 (1,060 vs 662 ms) was not predicted.** A post waits for a random part of one 500 ms relay interval in
  v0 and of two in v1, and the two waits add up, so the tail grows more than the median. This fits the numbers
  (p95 grew by about 400 ms, p50 by about 225 ms) but I did not isolate it.
- **Stress.** v0 already used 2.9 of its 4 cores at the peak; with the monolith capped at 3 cores it has no headroom,
  its CPU sits at the cap (3.25 of 3 cores reported), requests queue (94 waiting for a DB connection, p95 717 ms) and
  notifications back up behind the same CPU. moderation-service used about 0.14 of its 1 core, so the static split
  leaves most of that CPU idle while the monolith starves. That is a property of a fixed split, not of moderation.

## What got better and what got worse

Better:

- Moderation no longer runs inside the monolith: a slow or failing model cannot occupy the monolith's threads or
  database connections, and its data and failures are isolated (own database, own dead-letter topic).
- Expected-load latency, error rate and notifications are unchanged: p95 9 ms, 0 errors.
- Application memory is not higher than v0 (1,085 against 1,115 MiB), and two independently sized services.

Worse:

- Upload to published: p50 +225 ms (440 to 665), p95 +400 ms (662 to 1,060), from the second relay and Kafka hop.
- Under ten times the load, the monolith's 3 CPUs are a hard limit and latency collapses (p95 19 to 717 ms), where v0
  with 4 CPUs coped. The capacity of the system as a whole went down with this split.
- Two things to run, build and test: CI `test` is about 30 s slower, and a new database, key and topic have to exist.
- moderation-service is close to its memory limit (452 of 512 MiB).

## Limits of these numbers

- One laptop, no network between client and server; load generator and system under test share the machine.
- Power: v1 ran on battery with Low Power Mode off (recorded in `meta.json`). v0's power source was not recorded (the
  harness started recording it after the v0 runs), so this is an uncontrolled difference. On Apple silicon, battery
  power alone does not lower CPU performance; Low Power Mode does, and the harness refuses to run with it on.
- Stress, and the traced run, are single runs. The 3-run median is only for the expected-load table.
- The small data set (100 posts, 50 users) and one partition per topic, as in v0.
- Discarded: no measured run was thrown away. The first attempt at the traced run failed to start three times because
  Docker could not reach Docker Hub while building (a short network outage on the machine, the same outage also made
  `gh` fail for a few minutes); no data was produced and the empty folders were deleted. The traced result is from the
  fourth attempt. Two 20-second smoke runs (plain and traced) were used to check the harness and are not committed.
