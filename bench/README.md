# bench: the fixed load test

One harness that measures every version of InstaKlon (v0 monolith, later v1..v5 as services are split out). A number
is only comparable across versions if everything else is the same, so the harness fixes:

| fixed | how |
|---|---|
| code under test | the current git commit; the run refuses a dirty tree (`--allow-dirty` to override) and records the sha |
| data | seeded through the real API: 50 users (`bench_u0..49`), 10 posters x 10 posts, everyone follows the posters, 10 likes each; fresh database before every run |
| traffic | `load-test.js`, fixed rates and mix, fixed random seed |
| resources | the compose overlay below |
| repetition | 3 runs, the **median** is reported (per-run values are kept to show spread) |
| what is recorded | k6 summary, `docker stats`, Prometheus maxima, host and Docker VM facts |

## Resource budget

The application under test gets **4 CPUs and 2 GiB in total**. In v0 that was one container; from v1 the same total is
split across the application's services (the split is in the table). Infrastructure limits stay identical in every
version. `summary.md` reports the sum over the application's containers (`instaklon-app`, `instaklon-moderation-service`,
`instaklon-api-gateway`, `instaklon-notification-service`), so every version compares with v0's one.

| container | CPUs | memory | note |
|---|---:|---:|---|
| app (monolith) | 2.25 (v2: 2.75, v1: 3, v0: 4) | 896 MiB (v2: 1152 MiB, v1: 1.5 GiB, v0: 2 GiB) | JVM heap = 75% of the limit (`-XX:MaxRAMPercentage=75`) |
| moderation-service (from v1) | 0.5 (v1: 1) | 512 MiB | same JVM setting |
| api-gateway (from v2) | 0.75 | 384 MiB | same JVM setting |
| notification-service (from v3) | 0.5 | 256 MiB | same JVM setting; the four application containers add up to exactly 4 CPUs / 2 GiB (2.25 + 0.75 + 0.5 + 0.5, 896 + 384 + 512 + 256 MiB), as in v0 to v2 |
| postgres | 2 | 768 MiB | |
| kafka | 1 | 1 GiB | heap fixed at 384 MiB |
| redis | 0.5 | 128 MiB | |
| garage | 1 | 256 MiB | |
| nsfw-model | 2 | 1 GiB | |
| prometheus, grafana | 0.5 each | 256 MiB each | outside the app budget |
| jaeger (only with `--traced`) | 1 | 512 MiB | outside the app budget |

The limits are ceilings. Sum of memory limits is about 5.6 GiB of the ~7.6 GiB Docker VM. Changing a limit
changes the baseline: do it only together with a new baseline for every version.

The gateway limits requests per user with counters in Redis database 1 (flushed before every run with the rest of the
bench state). Its default limits (100 requests per second per user, burst 200; 50 per second per address, burst 100) sit
above the busiest user of the stress run, so the benchmark never receives a 429 ([ADR-0011](../docs/adr/0011-edge-authentication-and-rate-limit.md)
has the arithmetic); `RateLimitDefaultsTest` fails if someone lowers them below that. `summary.md` has a line "429 responses" (k6's
`http_reqs` with status 429, all scenarios, setup included) so a report can state that the limiter never fired; a
nonzero count invalidates the run as a latency measurement.

Tracing is off in the measured runs (`INSTAKLON_TRACING_SAMPLING=0` in the overlay, no Jaeger), like in v0, so the
numbers stay comparable ([ADR-0008](../docs/adr/0008-distributed-tracing.md)). `--traced` is the one exception: it
samples every request (1.0), starts Jaeger and writes to a folder with the suffix `-traced`, only to report what tracing
costs. Never compare a `-traced` folder with the untraced ones as a version's result.

## How moderation-service is run (v1)

`run.sh` builds and starts it next to the monolith, with its own state:

* database `moderation_bench` on the same Postgres, dropped and recreated before every run (the dev database
  `moderation` is never touched); the monolith keeps `instaklon_bench`;
* the bench bucket `instaklon-bench` with its read-only Garage key (it may download photos, not write them);
* Kafka: before every run `run.sh` deletes the 14 topics of the application (the seven in `Topics.java` and their `.DLT`; one
  list in `run.sh` feeds both the delete and the wait) and the consumer groups `instaklon-moderation`, `moderation-service`
  and `notification-service`, then waits until they are gone. Up to v2 the list had six topics (`post-reviewed` and
  `review-item-seeded` were missing, see the v3 report). The
  services declare the topics again when they start, and both groups start from `earliest` on an empty log, so a
  message left over from the previous run cannot reach this one (v0 relied on committed offsets only, which did not
  cover a backlog left when a run ended);
* Prometheus scrapes it as the job `moderation-service` **without a token**: its actuator is on a
  management port (:8091) that nothing routes, and only exposes health, info, metrics and prometheus. It is reachable only
  inside the compose network and on this machine's localhost:8091, which is acceptable for a local benchmark. The benchmark
  sends no admin traffic, so the admin review API (:8081, ADR-0012) is not measured.

## How notification-service is run (v3)

Same pattern as moderation-service: database `notification_bench` (dropped and recreated before every run; the dev database
`notification` is never touched), `NOTIFICATION_DB_NAME` in the overlay, consumer group `notification-service` reset with the
Kafka topics, Prometheus job `notification-service` on its management port :8094 (not routed, no token), API on :8084 behind the
gateway's `/api/notifications/**` route. All four application containers are restarted before every run.

## Traffic (`MODE=full`, about 4.5 minutes)

* `mixed` (the comparable numbers): 12 iterations/s for 2 min, ramp to 150/s over 30 s, hold 60 s, ramp back over
  30 s. Feed 50%, discover 25%, like+unlike 15%, comment 10%, 1 s think time.
* `upload_pipeline`: 1 upload/s for 4 min; polls the post every 200 ms until it is no longer `PENDING`. Metric
  `upload_to_published`: how long upload -> outbox -> Kafka -> moderation -> status update takes. It changes when
  moderation becomes its own service (v1).
* `notify_pipeline`: 2 likes/s for 4 min, each on a never-liked (actor, post) pair; the post's author polls the
  notification list until that LIKE appears. Metric `like_to_notification`: how long like -> outbox -> Kafka ->
  notification takes. It changes when notifications become their own service (v3).

Latency and error rate come **only from `mixed`** (`http_req_duration{scenario:mixed}`); polling is tagged `poll:true`
and runs in other scenarios. Other modes: `--stress` (mixed peak 1500/s, 50 ms think time, up to 600 VUs; to look
for the limit, not for comparison), `--smoke` (everything about 20 s, to check the harness). Each measured run is
preceded by a 30 s warm-up whose output is discarded.

## Run

```
bench/run.sh v0                     # 3 runs, ~25 minutes, clean git tree required
bench/run.sh v0 --runs 1 --smoke --allow-dirty
bench/run.sh v1 --stress --runs 1
bench/run.sh v1 --traced --runs 1   # tracing at 100% + Jaeger; folder suffix -traced
bench/run.sh v0 --keep              # leave the stack running afterwards
```

Needs Docker, `k6` and `python3`. The script builds the application images from the working tree, starts the
infrastructure, creates the bench bucket, and for every run resets the databases, Redis and Kafka, starts the services,
warms them up, measures.
All traffic (k6) goes through the api-gateway on :8080; the monolith listens on :8082 (actuator on :8083) and
moderation-service on :8081 (actuator on :8091), notification-service on :8084 (actuator on :8094). It refuses to run when something else listens on one of these ports (for example a dev
service started with mvnw).
Afterwards it runs `bench/aggregate.py` and stops the containers (`stop`, never `down -v`).

## Results

`bench/results/<version>/<UTC yyyymmdd-HHMM>-<sha7>[-stress][-traced]/`: `meta.json`, `summary.md` (the table to paste into a version
report), `summary.json`, and per run `run-N/`: `report.html` (k6 dashboard), `summary-k6.json`, `k6.log`,
`stats.csv`, `prometheus.json`. All of it is meant to be committed.

## Watching a run

With the stack up (during a run, or after `--keep`): Grafana http://localhost:3000 (anonymous viewer, dashboard
"InstaKlon bench"), Prometheus http://localhost:9090. Prometheus scrapes `/actuator/prometheus` of the monolith on its management port
(`app:8083`, no token: that port is not routed and is published on 127.0.0.1 only), like the other services.

## Never against the dev database

The bench uses its own databases `instaklon_bench`, `moderation_bench` and `notification_bench` (dropped and recreated before each run),
Redis database 1 and the bucket `instaklon-bench`; `run.sh` only ever drops or flushes those. Do not point `BASE_URL` at anything else.
