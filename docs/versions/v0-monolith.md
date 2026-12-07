# v0: the monolith baseline

| | |
|---|---|
| Version | `v0` |
| Measured commit | `9e94787` |
| Date | 2026-11-12 |
| Services | 1 application (plus Postgres, Kafka, Redis, Garage, NSFW model) |
| Results | [`bench/results/v0/`](https://github.com/yusufguc/monolith-to-microservices/tree/main/bench/results/v0/) |

v0 is the starting point of the series: one Spring Boot application with one PostgreSQL database. Every later version
(v1 to v5) splits one part out into its own service and is measured with the same harness ([`bench/`](https://github.com/yusufguc/monolith-to-microservices/blob/main/bench/README.md)),
so each step shows what it gained and what it cost.

## Architecture

```mermaid
flowchart LR
  U["Browser<br/>React SPA"] -->|REST /api| APP
  subgraph APP["InstaKlon monolith (Spring Boot 4.1, Java 21)"]
    direction TB
    A1["user, auth, rate limit"]
    A2["post, media"]
    A3["follow, engagement, feed, profile"]
    A4["notification"]
    A5["moderation"]
    A6["outbox relay"]
  end
  APP --> PG[("PostgreSQL")]
  APP --> R[("Redis<br/>trending, cache, rate limit")]
  APP --> G[("Garage S3<br/>photos")]
  A5 -->|HTTP| N["NudeNet model"]
  A6 -.->|publishes| K{{"Kafka<br/>post-uploaded, notifications"}}
  K -.->|consumes| A5
  K -.->|consumes| A4
```

Kafka is already in use, but the monolith publishes and consumes its own events. Moderation is therefore already
decoupled from the request that uploads a photo, which makes it the first candidate to split out (v1).

Main mechanisms:

- **Async moderation:** an upload stores the photo, then saves the post as `PENDING` and a `post-uploaded` event in one
  transaction (transactional outbox). The request returns at once; a Kafka consumer asks the NSFW model and sets the
  status (`PUBLISHED`, `FLAGGED` for admin review, `REJECTED`).
- **Outbox relay and idempotent consumers:** delivery is at least once, so consumers tolerate duplicates.
  `PendingPostSweeper` re-sends posts that stayed `PENDING` (for example while the model was down).
- **Auth:** 15-minute access token, httpOnly refresh cookie with rotation, a 60-second grace window and reuse detection.
- **Redis:** Discover ranking (sorted set), user cache, rate-limit counters. The API keeps working if Redis is down.
- **Keyset pagination** and a single privacy rule (`PostAccessPolicy`).

## Quality

| | |
|---|---|
| Backend tests | 262, 0 failures |
| Frontend tests | 323 in 27 files, 0 failures |
| Backend coverage (JaCoCo) | 92.1% lines, 80.4% branches (measured 2026-11-07; since then the backend was only renamed) |
| CI on `9e94787` | test 4 min 39 s, frontend 55 s, docker 1 min 1 s |
| Size | about 5,100 lines of Java (main), 4,500 lines of TypeScript (non-test), 17 Flyway migrations |

## Load test

How it was measured: [`bench/README.md`](https://github.com/yusufguc/monolith-to-microservices/blob/main/bench/README.md). In short:

- Seeded data: 50 users, 10 of them post 10 posts each, everyone follows them, 10 likes per user. The bench database is
  recreated before every run.
- Three scenarios run together for about 4.5 minutes:
  - `mixed`: feed 50%, Discover 25%, like and unlike 15%, comment 10%. It runs at 12 iterations/s for 2 minutes,
    then ramps to 150/s and holds there for 60 s.
  - `upload_pipeline`: one upload per second, measured until the post leaves `PENDING`.
  - `notify_pipeline`: two likes per second, measured until the author sees the notification.
- Three runs; the tables show the **median** and every run.
- Fixed resource budget, identical in every version:

| container | CPUs | memory |
|---|---:|---:|
| application under test (total) | 4 | 2 GiB |
| postgres | 2 | 768 MiB |
| kafka | 1 | 1 GiB |
| nsfw-model | 2 | 1 GiB |
| garage | 1 | 256 MiB |
| redis | 0.5 | 128 MiB |

- Machine: Apple M4 (10 cores, 16 GB), Docker Desktop VM with 10 CPUs and 7.6 GiB, k6 v2.3.0. Load generator and
  system under test share the machine.

### Results: expected load (peak 150 iterations/s)

| metric | median | run 1 | run 2 | run 3 |
|---|---:|---:|---:|---:|
| latency p50 / p95 / p99 (ms) | **3 / 10 / 15** | 3 / 10 / 15 | 3 / 10 / 15 | 3 / 11 / 19 |
| error rate | **0.00%** | 0.00% | 0.00% | 0.00% |
| requests (mixed) | 17,440 | 17,440 | 17,453 | 17,419 |
| upload to published p50 / p95 (ms) | **440 / 662** | 429 / 654 | 440 / 662 | 448 / 662 |
| like to notification p50 / p95 (ms) | **412 / 630** | 410 / 630 | 412 / 631 | 413 / 629 |
| pipeline timeouts | **0** | 0 | 0 | 0 |
| app memory, max (MiB) | **1,115** of 2,048 | 1,324 | 1,115 | 1,101 |
| app CPU, max (cores) | **1.1** of 4 | 1.7 | 1.0 | 1.1 |
| all containers memory, max (MiB) | **1,806** | 1,989 | 1,806 | 1,803 |
| requests waiting for a DB connection, max | **0** | 0 | 0 | 0 |
| outbox backlog, max (events) | **27** | 27 | 25 | 251 |

Latency is the `mixed` scenario only, measured by the client. The pipelines' polling requests are excluded.

### Results: stress (peak 1,500 iterations/s, one run)

| metric | value |
|---|---:|
| requests | 157,223 (mixed), about 1,700 requests/s while holding the peak |
| error rate | **0.00%** |
| latency p50 / p95 / p99 (ms) | **2 / 19 / 38** |
| upload to published p50 / p95 (ms) | 450 / 673 |
| like to notification p50 / p95 (ms) | 420 / 638 |
| app CPU, max | **2.9 of 4 cores (72%)** |
| app memory, max | 1,080 MiB of 2,048 |
| requests waiting for a DB connection, max | 0 |
| outbox backlog, max | 201 events, drained |
| iterations k6 could not start in time | 126 of 137,395 (0.1%), during the ramp; a client-side limit |

### What the numbers say

- **Ten times the expected load holds without errors.** p95 grows from 10 to 19 ms and p99 from 15 to 38 ms. That is the
  start of queueing, not saturation.
- **CPU is the next limit.** At the stress peak the application used 72% of its 4-CPU budget. Above roughly 70-80% the
  queue in front of the CPU grows quickly and latency rises sharply. So with this budget the stress peak is close to the
  capacity of v0. This matters for v1, where the same 4 CPUs are shared by two services.
- **The asynchronous paths are bounded by the outbox relay, not by load.** Upload-to-published (440 ms) and
  like-to-notification (412 ms) are almost equal, although one calls the NSFW model and the other only writes a row. Both
  wait for the relay, which wakes every 500 ms (on average 250 ms of waiting), plus the client's 200 ms polling (on
  average 100 ms). Under ten times the load they move by only about 10 ms.
- **The database pool and the outbox keep up.** No request waited for a connection, and the outbox backlog always
  drained back to zero.

### Compared with the first baseline (historical)

The first baseline ([`docs/load-test-baseline.md`](../load-test-baseline.md)) ran outside Docker without resource limits,
before the stress fixes. Absolute numbers are not comparable. What changed under the same tenfold load:

| at about 1,700 requests/s | first baseline (before fixes) | v0 |
|---|---:|---:|
| server errors | 2 (like races) | 0 |
| requests waiting for a DB connection | up to 123 | 0 |
| outbox backlog | 22,845, not drained by the end | 201, drained |
| p95 latency | 57.7 ms | 19 ms |

These are the effects of three fixes: the relay sends in batches, the like endpoints handle concurrent requests (409/404
instead of 500), and the connection pool went from 10 to 30.

### Limits of these numbers

- Everything ran on one laptop, so there was no network between client and server. Real users add 20 to 100 ms of network time.
- The data set is small (100 posts, 50 users); queries get slower as tables grow.
- One instance of the application; one Kafka partition per topic.
- The first attempt on this commit was discarded because the laptop went to sleep in the third run (connections reset,
  18% errors). `bench/run.sh` now keeps the machine awake while it runs.

## Expectations for v1 (moderation-service)

Written before v1 exists, so that v1 can be checked against them:

- **Upload to published:** about **+250 ms at p50**. The decision then travels through a second outbox relay (the
  moderation service's own) before the monolith updates the post.
- **Like to notification:** unchanged. Notifications stay in the monolith in v1.
- **Request latency (mixed):** unchanged at expected load, because moderation is not on the request path. Under stress it
  may get worse, since the monolith then has less than the full 4 CPUs.
- **Total memory:** about **+300 to 500 MiB**, for a second JVM.
