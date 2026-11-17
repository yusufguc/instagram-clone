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

The application under test gets **4 CPUs and 2 GiB in total**. Today that is one container; in later versions the same
total is split across the services. Infrastructure limits stay identical in every version.

| container | CPUs | memory | note |
|---|---:|---:|---|
| app (under test) | 4 | 2 GiB | JVM heap = 75% of the limit (`-XX:MaxRAMPercentage=75`) |
| postgres | 2 | 768 MiB | |
| kafka | 1 | 1 GiB | heap fixed at 384 MiB |
| redis | 0.5 | 128 MiB | |
| garage | 1 | 256 MiB | |
| nsfw-model | 2 | 1 GiB | |
| prometheus, grafana | 0.5 each | 256 MiB each | outside the app budget |

The limits are ceilings. Sum of memory limits is about 5.6 GiB of the ~7.6 GiB Docker VM. Changing a limit
changes the baseline: do it only together with a new baseline for every version.

Tracing is off in the benchmark (`INSTAKLON_TRACING_SAMPLING=0` in the overlay, no Jaeger), like in v0, so the numbers
stay comparable ([ADR-0008](../docs/adr/0008-distributed-tracing.md)).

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
bench/run.sh v0 --keep              # leave the stack running afterwards
```

Needs Docker, `k6` and `python3`. The script builds the app image from the working tree, starts the infrastructure,
creates the bench bucket, and for every run resets the database and Redis, starts the app, warms it up, measures.
It refuses to run when something else listens on :8080 (for example the dev app started with mvnw).
Afterwards it runs `bench/aggregate.py` and stops the containers (`stop`, never `down -v`).

## Results

`bench/results/<version>/<UTC yyyymmdd-HHMM>-<sha7>/`: `meta.json`, `summary.md` (the table to paste into a version
report), `summary.json`, and per run `run-N/`: `report.html` (k6 dashboard), `summary-k6.json`, `k6.log`,
`stats.csv`, `prometheus.json`. All of it is meant to be committed.

## Watching a run

With the stack up (during a run, or after `--keep`): Grafana http://localhost:3000 (anonymous viewer, dashboard
"InstaKlon bench"), Prometheus http://localhost:9090. Prometheus scrapes `/actuator/prometheus`, which needs an admin
token; `run.sh` creates a `bench_prom` admin user and a token file (git-ignored) for it every run.

## Never against the dev database

The bench uses its own database `instaklon_bench` (dropped and recreated before each run), Redis database 1 and the
bucket `instaklon-bench`; `run.sh` only ever drops or flushes those. Do not point `BASE_URL` at anything else.
