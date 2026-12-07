# v3: notification-service

| | |
|---|---|
| Version | `v3` |
| Measured commit | `983b2fb`, the same tree as `6f34c5f` on `main` (the commits after it only add `bench/results/` and documents; no code changed) |
| Date | 2026-11-23 |
| Services | 4 applications: api-gateway + monolith + moderation-service + notification-service (plus Postgres, Kafka, Redis, Garage, NSFW model) |
| Results | [`bench/results/v3/`](https://github.com/yusufguc/monolith-to-microservices/tree/main/bench/results/v3/) |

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

## Pull requests

| PR | What it did |
|---|---|
| [#69](https://github.com/yusufguc/monolith-to-microservices/pull/69) | notification-service in shadow mode: it reads the `notifications` topic with its own consumer group into its own table ([ADR-0013](../adr/0013-notification-service.md)) |
| [#70](https://github.com/yusufguc/monolith-to-microservices/pull/70) | `user-events`: the monolith publishes every user on a compacted topic (and seeds the existing ones), the service keeps a copy of the names |
| [#71](https://github.com/yusufguc/monolith-to-microservices/pull/71) | The monolith's existing notifications are copied once into the service, and the gateway routes `/api/notifications/**` to it |
| [#72](https://github.com/yusufguc/monolith-to-microservices/pull/72) | The monolith's notification read side is deleted (its table stays as an archive, a guard test keeps it that way); each service publishes its own OpenAPI document and `gen:api` joins them |
| this PR | The benchmark with the four-way budget split, this report and the explainer |

## Step-by-step explainer

[`v3-notification-service.explainer.html`](https://yusufguc.github.io/monolith-to-microservices/versions/v3-notification-service.explainer.html) follows one like through the four
migration steps (shadow service, user names, import and switch of the reads, deletion of the old code) and then the
benchmark, in 16 animated steps on one diagram. It is a single self-contained file in Turkish and English (the buttons at
the top switch); download it or open it from a clone in any browser. `#en-8` at the end of the address opens step 8 in
English.

![Step 2 of the explainer: a second reader, its own group, its own table](img/v3-step-2.png)

## Architecture

```mermaid
flowchart LR
  U["Browser<br/>React SPA"] -->|":8080"| GW["api-gateway<br/>(0.75 CPUs, 384 MiB)"]
  GW -->|"/api/**"| APP
  GW -->|"/api/admin/moderation/**"| MOD
  GW -->|"/api/notifications/**"| NOTIF
  subgraph APP["InstaKlon monolith (2.25 CPUs, 896 MiB)"]
    direction TB
    A1["user, post, media, feed, engagement"]
    A2["notification producer, outbox relay"]
    A3["apply verdicts and review decisions"]
  end
  subgraph MOD["moderation-service (0.5 CPUs, 512 MiB)"]
    direction TB
    M1["post-uploaded consumer"]
    M2["admin review queue, outbox relay"]
  end
  subgraph NOTIF["notification-service (0.5 CPUs, 256 MiB)"]
    direction TB
    N1["notifications, user-events, notification-imports consumers"]
    N2["notifications API (token check, username join)"]
  end
  APP --> PG[("PostgreSQL<br/>instaklon")]
  MOD --> PG2[("PostgreSQL<br/>moderation")]
  NOTIF --> PG3[("PostgreSQL<br/>notification")]
  A2 -.->|"post-uploaded, notifications, user-events, notification-imports"| K{{"Kafka"}}
  K -.->|"post-uploaded"| M1
  K -.->|"notifications, user-events, notification-imports"| N1
  M2 -.->|"post-moderated, post-reviewed"| K
  K -.->|"post-moderated, post-reviewed"| A3
```

What moved: the notification table, the consumer of the `notifications` topic and the API. What did not: the producers
(likes, comments, follows and rejections are still recorded by the monolith, which still writes the event to its outbox),
and the event itself. The one extra thing the monolith now does for the service is publish `user-events`, because the
notification list shows the actor's name and the users stay in the monolith's database.

## Quality

| | v0 | v1 | v2 | v3 |
|---|---:|---:|---:|---:|
| Backend tests | 262, 0 failures | 315, 0 failures (CI) | 436, 0 failures (local) | **487, 0 failures (local `./mvnw -B -o test`)** |
| Frontend tests | n/a | n/a | 323 | **323, 0 failures (vitest, 27 files)** |
| CI `test` job | 4 min 39 s | 5 min 06 s | not measured | **7 min 43 s** (CI run on `3d15b5f`, which holds all of v3's code; the job, not the workflow) |
| Backend coverage | 92.1% lines | not re-measured | not re-measured | not re-measured |

The 487 backend tests are the sum over the six modules: events 17, outbox 24, monolith 302, moderation-service 43,
notification-service 37, api-gateway 64. They ran locally on the benchmark laptop in 5 min 21 s with Garage running as CI
does. Frontend lint (`oxlint --deny-warnings`) and the production build are clean. The CI time was read with
`gh run view`; this PR changes only `bench/`, documents and results.

## Harness changes for this version

The harness had to learn about the fourth service before anything could be measured (commit `e097147`):

- **Budget.** Still 4 CPUs / 2 GiB for the application, now monolith 2.25 CPUs / 896 MiB, api-gateway 0.75 / 384 MiB,
  moderation-service 0.5 / 512 MiB, notification-service 0.5 / 256 MiB (JVM heap 75% of the limit like the others).
  `meta.json` records what Docker enforced (`docker inspect`): `app` 2.25 CPUs (NanoCpus 2.249999872, a Docker rounding) /
  896 MiB, gateway 0.75 / 384, moderation 0.5 / 512, notification 0.5 / 256.
- **Own database.** `notification_bench`, dropped and recreated with the other two bench databases before every run (the
  dev `notification` database is never touched); the service reads its name from `NOTIFICATION_DB_NAME`.
- **Prometheus** scrapes `notification-service:8094` (management port, not routed); `run.sh` and `aggregate.py` record its
  heap and process CPU next to moderation-service's, and the application-budget sums include its container.
- **All 14 Kafka topics and 3 consumer groups are reset before every run, from one list.** The project defines seven
  topics (`post-uploaded`, `post-moderated`, `notifications`, `post-reviewed`, `review-item-seeded`, `user-events`,
  `notification-imports`) and a `.DLT` sibling for each; the delete loop and the wait loop of `run.sh` are both built from
  that one list, so they cannot drift. The groups are `instaklon-moderation` (the monolith's default group),
  `moderation-service` and `notification-service`. The gateway needed no change: the compose file already routes
  `/api/notifications/**` to notification-service.
- All four application containers are restarted before every run (as the gateway was in v2).

### The topics that were missing since v2

Until this version the reset list had six topics: it lacked `post-reviewed` and `review-item-seeded` (`user-events` and
`notification-imports` did not exist yet). Could that have affected v2's numbers? Probably not, but this is reasoning,
not something checked: the benchmark sends no admin traffic, so nothing is published to `post-reviewed` during a run, and
`review-item-seeded` is only produced by a one-time migration of the monolith that finds no flagged or rejected posts in a
fresh database. What could have leaked in is a message left in those two topics by earlier use of the same Kafka
(development), read again after the consumer groups were deleted (they were, every run) and applied to a database that
does not know the posts, where the conditional update changes nothing. The contents of those topics were not inspected
during the v2 measurement, so a few such replays cannot be ruled out; they would cost a little CPU at start-up, not
change the traffic pattern. v0 and v1 are unaffected: those topics did not exist.

### Checked before measuring (smoke run, discarded)

One `--smoke` run (about 20 s of traffic) of the new harness, results not committed:

- the four application containers ran with exactly the limits above (`docker inspect`), `OOMKilled=false`, 0 restarts;
- the three bench databases and Redis db 1 were reset (`Resetting state: databases instaklon_bench, moderation_bench and
  notification_bench`), and all four services reached `/actuator/health/readiness` UP;
- `like_to_notification` samples came back through the gateway from notification-service (p50 430 ms), with 0 notification
  timeouts, and Prometheus saw the `notification-service` target up;
- notification-service already showed 254 to 256 MiB of its 256 MiB there, with a JVM heap of 61 MiB, so the memory risk
  was visible before the measured runs (the prediction table above was not changed after this).

## Load test

Same harness, data and traffic as v0 to v2 ([`bench/README.md`](https://github.com/yusufguc/monolith-to-microservices/blob/main/bench/README.md)). The differences, all intended:
the budget is split four ways (above), and k6 still talks to the gateway on :8080. Machine: the same MacBook (M4, Docker VM
10 CPUs / 7.6 GiB), on battery power with Low Power Mode off (`pmset` reported battery in all three result folders, as in v1
and v2), k6 v2.3.0. Results: `bench/results/v3/20261123-2031-983b2fb` (3 runs), `...-stress` (1 run), `...-traced` (1 run).

![Step 14 of the explainer: stress, the monolith at its cap](img/v3-step-14.png)

### Results: expected load (peak 150 iterations/s)

| metric | v2 median | v3 median | v3 run 1 | run 2 | run 3 |
|---|---:|---:|---:|---:|---:|
| latency p50 / p95 / p99 (ms) | 3 / 10 / 18 | **3 / 12 / 26** | 3 / 12 / 26 | 3 / 12 / 23 | 3 / 12 / 29 |
| error rate | 0.00% | **0.00%** | 0.00% | 0.00% | 0.00% |
| 429 responses | 0 | **0** | 0 | 0 | 0 |
| requests (mixed) | 17,468 | 17,498 | 17,445 | 17,502 | 17,498 |
| upload to published p50 / p95 (ms) | 673 / 1,062 | **665 / 1,061** | 662 / 1,043 | 823 / 1,071 | 665 / 1,061 |
| like to notification p50 / p95 (ms) | 412 / 637 | **415 / 644** | 416 / 644 | 414 / 643 | 415 / 646 |
| pipeline timeouts | 0 | **0** | 0 | 0 | 0 |
| application memory, max, summed (MiB) | 1,504 | **1,766** | 1,766 | 1,748 | 1,768 |
| gateway / monolith / moderation / notification memory (MiB) | 337 / 660 / 510 / n/a | 333 / 663 / 512 / **256** | 333 / 667 / 512 / 256 | 331 / 652 / 512 / 256 | 340 / 663 / 512 / 256 |
| application CPU, max, summed (cores) | 1.3 | **1.7** | 2.0 | 1.7 | 1.2 |
| gateway / monolith / moderation / notification CPU (cores) | 0.46 / 1.03 / 0.14 / n/a | 0.57 / 1.07 / 0.17 / 0.41 | 0.68 / 1.07 / 0.21 / 0.50 | 0.57 / 1.01 / 0.16 / 0.41 | 0.42 / 1.08 / 0.17 / 0.33 |
| all containers memory, max (MiB) | 2,272 | **2,547** | 2,547 | 2,529 | 2,573 |
| JVM heap, max (MiB): monolith / moderation / notification | 109 / 78 / n/a | 109 / 83 / **68** | 110 / 83 / 71 | 107 / 84 / 64 | 109 / 83 / 68 |
| requests waiting for a DB connection, max | 0 | **0** | 0 | 0 | 0 |
| outbox backlog, max (monolith / moderation-service) | 73 / 4 | 91 / 3 | 25 / 3 | 105 / 2 | 91 / 3 |

Run 2's upload to published p50 (823 ms against 662 and 665) is an outlier. Nothing in the run marks it invalid (no sleep,
no harness error, no timeout), so it stays in the data; the median is unaffected and its p95 is in line.

### Results: stress (peak 1,500 iterations/s, one run)

| metric | v2 | v3 |
|---|---:|---:|
| requests (mixed) | 101,879 | 85,683 |
| error rate / 429 responses | 0.00% / 0 | 0.00% / 0 |
| latency p50 / p95 / p99 (ms) | 465 / 878 / 1,091 | **561 / 1,229 / 1,737** |
| upload to published p50 / p95 (ms) | 876 / 1,987 | 1,049 / 2,781 |
| like to notification p50 / p95 (ms) | 578 / 1,676 (0 timeouts) | 627 / 1,610 (0 timeouts) |
| monolith CPU, max | 2.78 of 2.75 cores | **2.46 of 2.25 cores** |
| gateway CPU, max | 0.80 of 0.75 | **0.88 of 0.75** |
| moderation-service / notification-service CPU, max | 0.16 of 0.5 / n/a | 0.17 of 0.5 / **0.49 of 0.5** |
| application memory, max (MiB) | 1,704 | 1,993 (notification-service 256 of 256) |
| requests waiting for a DB connection, max | 77 | **159** |
| iterations k6 dropped | 47,953 of 137,521 (35%) | **62,154 of 137,521 (45%)** |

One run; k6 exited with 99 (a latency threshold failed), recorded, not hidden. Nothing failed, it only got slow: no errors,
no 429, no pipeline timeouts. notification-service used 0.49 of its 0.5 core at the busiest sample, so it too was at its cap
during stress, though it was not the visible bottleneck.

![Step 15 of the explainer: memory](img/v3-step-15.png)

### Cost of tracing (one run, `--traced`)

| metric (expected load) | untraced, median of 3 | traced, 1 run |
|---|---:|---:|
| latency p50 / p95 / p99 (ms) | 3 / 12 / 26 | **4 / 21 / 118** |
| upload to published p50 / p95 (ms) | 665 / 1,061 | 667 / 1,243 |
| like to notification p50 / p95 (ms) | 415 / 644 | 426 / 658 |
| application memory, max, summed (MiB) | 1,766 | 1,822 (+56) |
| Jaeger, outside the app budget | n/a | 512 of 512 MiB, 0.41 core |

In v1 and v2 tracing was invisible in request latency; here p95 is 21 against 12 ms and p99 118 against 26. It is one run,
so it is not a measured cost, but it is the first time the traced run is visibly slower, with four services sending spans to
a Jaeger that is again at its memory limit (and may have dropped data). It was not investigated.

### Prediction against result

| prediction | result | verdict |
|---|---|---|
| like to notification p50 about 412 ms | 415 ms (runs 416, 414, 415); p95 644 vs 637 | hit |
| mixed p95 about 10 ms at 150 it/s | 12 ms in all three runs (v2: 10); p99 26 vs 18 | **miss, by 2 ms at p95 and 8 ms at p99** |
| stress p95 worse than 878 ms | 1,229 ms; 45% of iterations dropped (v2: 35%) | hit (direction); the size of the drop was not predicted |
| total memory +150 to +250 MiB | all containers 2,547 vs 2,272 MiB (**+275**); application containers 1,766 vs 1,504 (**+262**) | **miss, by about 25 MiB above the range** |
| risk: notification-service may not fit 256 MiB | not killed, no restart, no timeouts in any of the five runs (all `OOMKilled=false`, stats samples continuous); it showed 256 of 256 MiB in every run with a JVM heap of 64 to 78 MiB | did not materialise, but there is no headroom |

The p95 miss: the prediction assumed the move changes nothing for the requests of the `mixed` mix. What did change for them
is the monolith's CPU (2.75 to 2.25) and one more JVM sharing the host's CPUs. Which of these moved p95 and p99 was not
tested (there is no run with the same split and without notification-service); the smaller CPU share is a possible reason,
but that is a hypothesis. For the memory miss, the simplest reading is that the fourth JVM uses whatever its cap allows:
it sits at its limit, so the +262 MiB is mostly the cap itself (256) and the rest is noise between the other containers
(gateway -4, monolith +3, moderation +2). Whether notification-service would use less with a smaller heap or more with a
larger limit was not measured. The container figure includes page cache, so how much is reclaimable is unknown.

## What got better and what got worse

Better:

- Notifications have an owner: their own database and service. The monolith only produces the event; its consumer, API
  and the entity that served reads are gone (its table stays as an archive, with a test that keeps it that way).
- A like to its notification takes the same time as before (p50 415 ms), the browser's URLs and JSON are unchanged, and
  there were no errors, no rate-limit rejections and no timeouts in any run.
- Each service publishes its own API document, joined by `gen:api`, instead of one document describing everything.
- The harness resets every topic and group of the project from one list.

Worse:

- Memory: +262 MiB for the application containers, with a service that runs at 256 of 256 MiB.
- Request latency at expected load: p95 10 to 12 ms, p99 18 to 26 ms.
- Stress capacity again: p95 878 to 1,229 ms and 45% instead of 35% of iterations dropped; the four CPU shares (2.25, 0.75,
  0.5, 0.5) leave the monolith and the gateway over their caps while the notification path itself needed little.
- One more service to run, secure (it checks tokens itself) and keep in step, and a username copy to keep correct.

## Open issues

- **notification-service has no memory headroom.** 256 of 256 MiB in every run. The measured runs survived; a burst or a
  new feature might not. Raising the limit changes the budget for every version, so it needs a decision (and a baseline
  for the earlier versions), not a silent change.
- **The budget split is a guess** and untuned: moderation-service uses 0.17 of 0.5 CPU while the monolith and the gateway
  are over their caps at stress.
- **The p95 and p99 rise is unexplained** (see above).
- **The traced run was slower** for the first time (one run, not investigated); Jaeger was at its 512 MiB limit.
- The v2 harness never reset `post-reviewed` and `review-item-seeded` (see above); v2's numbers were not re-measured.
- Postgres' memory use rose from 93 to 127 MiB with a third bench database; not investigated.

## Limits of these numbers

- One laptop, no network between client and server; load generator and system under test share the machine.
- Power: on battery with Low Power Mode off (recorded in `meta.json`), like v1 and v2.
- Stress and the traced run are single runs; the 3-run median is only for the expected-load table.
- The small data set (100 posts, 50 users) and one partition per topic. The monolith's copy of existing notifications
  (V22) and users (V21) is empty in a fresh benchmark database, so the import path is covered by tests, not by the numbers.
- The prediction was committed before the measured runs (commit `983b2fb`); the smoke run came after it and its numbers
  were read, which is why the memory risk was no surprise, but the table was not changed.
- **Discarded attempts, none of them a measurement.** The first smoke attempt failed in the image build because the machine
  had no network (the JDK base image could not be pulled); a second one was interrupted by a crash of the working session
  and left empty result folders. Both were deleted and the smoke run was redone once the image was available. The measured
  runs (3 + stress + traced) all completed on the first try: no run was invalid or discarded.

## Reproduce

```
bench/run.sh v3                     # 3 runs, about 25 minutes, clean git tree required
bench/run.sh v3 --stress --runs 1
bench/run.sh v3 --traced --runs 1
```

Needs Docker (with the `eclipse-temurin:21-jdk` and `-jre` images available), `k6` and `python3`; see
[`bench/README.md`](https://github.com/yusufguc/monolith-to-microservices/blob/main/bench/README.md). The container names, ports and budget are in `bench/compose.bench.yml`.
