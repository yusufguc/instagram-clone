# Load test baseline

> Superseded: the method is now `bench/` (see [bench/README.md](https://github.com/yusufguc/monolith-to-microservices/blob/main/bench/README.md)); the numbers below are historical.

A measured starting point for the monolith, taken before any change to its structure, so that later work (splitting
it up, adding instances, changing the database) can be compared against numbers instead of impressions.

**This is a laptop run.** The load generator, the API, Postgres, Kafka, Redis, Garage and the model service all ran
on one machine, so the figures show how the code behaves under this load on this hardware, not what a deployment
would deliver. Treat them as a reference to repeat, not as a promise.

## What was measured

| | |
|---|---|
| Code | commit `2b47554` (health and metrics endpoints included), run from the packaged jar |
| Machine | Apple M4, 10 cores, 16 GB; Docker Desktop VM with 7.6 GB for Postgres 16, Kafka, Redis, Garage, the model |
| JVM | Temurin/OpenJDK 21, default settings (4 GiB maximum heap) |
| Tool | k6 v2.3.0, `k6/load-test.js` |
| Instances | one API instance, one Postgres, one Kafka partition per topic |

**Data.** `setup()` registers 50 users; 10 of them each upload 10 posts (100 posts); every user follows those 10
(490 follows, so a feed holds up to 100 posts and has to be assembled); every user likes 10 random posts (so Discover
has a ranking). Without the follows every feed is empty and the test measures a request that does no work: the first
version of the script did exactly that and looked better than it was.

**Traffic.** Each iteration is one of: read the feed (50%), read Discover (25%), like and take the like back (15%),
write a comment (10%), then sleep a second.

| Phase | Load |
|---|---|
| Average | 12 iterations/s for 2 minutes (the README's stated average) |
| Peak | ramp 12 to 150 iterations/s over 30 s, hold 150 for 60 s, ramp back over 30 s (the README's stated peak) |

The load test writes real data, so it must not run against a database anyone cares about. Run it against its own
database and its own Redis database:

```
docker exec instaklon-postgres psql -U instaklon -d postgres -c "create database instaklon_k6"
INSTAKLON_DB_NAME=instaklon_k6 java -jar target/*-SNAPSHOT.jar --spring.data.redis.database=1
k6 run k6/load-test.js
```

(Stop any other instance first: two instances would share the Kafka consumer group.)

## Results

| | |
|---|---|
| Requests | 18,620 (average 71 requests/s over the whole run; about 170/s while holding the peak) |
| Failed requests | **0** (0.00%) |
| Checks | 15,835 of 15,835 passed |
| Response time, client side | avg 5.3 ms, median 3.6 ms, p90 10.7 ms, **p95 15.2 ms**, max 81.6 ms |
| Thresholds | `p(95) < 500 ms` passed, `failed rate < 1%` passed |
| Dropped iterations | 105 of 15,300 (0.7%), while k6 was still adding virtual users at the start of the ramp |

Server-side time per endpoint (Micrometer, over the run):

| Endpoint | Requests | p50 | p95 | p99 |
|---|---:|---:|---:|---:|
| `GET /api/feed` | 7,592 | 4.4 ms | 12.0 ms | 15.7 ms |
| `GET /api/discover` | 3,840 | 5.1 ms | 14.5 ms | 16.6 ms |
| `POST /api/posts/{id}/like` | 2,594 | 2.9 ms | 7.8 ms | 10.4 ms |
| `DELETE /api/posts/{id}/like` | 2,285 | 2.2 ms | 5.2 ms | 6.8 ms |
| `POST /api/posts/{id}/comments` | 1,478 | 3.7 ms | 9.9 ms | 12.0 ms |

Resources, sampled every five seconds from the API's own metrics:

| | |
|---|---|
| API process CPU | at most 4% during the average phase and 6% during the peak phase (of all 10 cores); 14% briefly during `setup()` |
| Database connections | at most 2 of 10 in use, none ever waiting |
| Live threads | 57 |

At 150 iterations/s the machine is barely working, so this run shows that the targets are comfortably met, not where
the system gives out. The exploratory run below looks for that.

## What the run showed about the background machinery

The two numbers that matter for this design are the ones the system exports about itself:
`instaklon_outbox_unsent_events` and `instaklon_posts_pending_moderation`.

- **Steady load: a small backlog.** The outbox held at most 2 events during the average phase and at most 29 during
  the peak phase; no post was waiting for moderation.
- **A burst does build one, and it clears.** The 100 uploads, 490 follows and 500 likes in `setup()` arrive within a
  few seconds and produce roughly a thousand events. The outbox peaked at **685 waiting events** and was empty about
  fifteen seconds later; up to **44 posts** waited for moderation and were done within five seconds.
- **The outbox relay's capacity is the number to watch.** Measured with no load on the system, the single relay
  drains **85 events/s** (it sends one event at a time and waits for Kafka to acknowledge each). At the peak the
  API produced about 35 events/s (a notification per like and per comment), so there is a factor of about two and
  a half of headroom. A sustained load above 85 events/s makes the backlog, and the delay before a notification
  arrives, grow without end; the next section shows it happening.

## Looking for the limit (exploratory)

The same script with the peak raised tenfold and the pause between actions shortened:

```
k6 run -e PEAK_RATE=1500 -e THINK_TIME=0.05 -e MAX_VUS=600 k6/load-test.js
```

The target was met: 1,500 iterations/s (about 1,700 requests/s) held for a minute. The run is not a pass or fail
test; what matters is which part gives out first.

| | |
|---|---|
| Requests | 158,198, of which 2 failed (both server errors, explained below) |
| Response time, client side | avg 12.2 ms, median 5.4 ms, p90 24.2 ms, **p95 57.7 ms**, max 324 ms |
| Server side, feed / Discover | p95 52 ms, feed p99 126 ms |
| API process CPU | peak 30%, 20% on average over the peak phase |
| Database connections | **10 of 10 in use, up to 123 requests waiting for one** |
| Outbox backlog | **up to 22,845 events**, and still about 16,000 a few minutes after the load stopped |

What gave out, in the order it showed:

1. **The outbox relay.** At this rate the API produces several hundred events a second against a drain of 85/s, so
   the backlog grew by about 300 events a second; at 85/s, 22,845 events take about four and a half minutes to
   clear once the load ends. Nothing was lost, but notifications arrive minutes late. This is the first limit, and
   it is not about CPU.
2. **The database connection pool.** With the default of 10 connections, requests queued for one while the
   processor was at 30%. The pool, not the code, caps throughput here.
3. **Two server errors, both races in the likes endpoints**, visible in the log. Two concurrent likes of the same post
   by the same user both pass the "already liked?" check and the second insert hits the unique constraint
   (`duplicate key value violates unique constraint "likes_post_id_user_id_key"`, answered with 500 instead of 409).
   Two concurrent unlikes both find the row and the second delete fails
   (`StaleStateException: ... delete from likes where id=?`, answered with 500 instead of 404). They need real
   concurrency to appear: they did not show up at 150 iterations/s.

### After the fixes

Each finding was fixed and the same run repeated (five runs, same script, same machine; runs 1 and 2 with the same
settings are shown separately because they differed):

| Run | p95 | Slowest request | Server errors | Most requests waiting for a connection | Largest outbox backlog |
|---|---:|---:|---:|---:|---:|
| Before: original code, pool of 10 | 57.7 ms | 324 ms | 2 | 123 | **22,845**, not drained by the end of the run |
| Fixed relay and likes, pool of 10, run 1 | 28.2 ms | 331 ms | 0 | 124 | 219 |
| Fixed relay and likes, pool of 10, run 2 | **344 ms** | 776 ms | 0 | 191 | 213 |
| Fixed relay and likes, pool of 30, run 1 | 18.8 ms | 787 ms | 0 | 2 | 216 |
| Fixed relay and likes, pool of 30, run 2 | 13.0 ms | 178 ms | 0 | 86 | 230 |

Two more runs used a build from before the metrics endpoints were merged, so they have no pool or backlog figures:
p95 356 ms with a pool of 10 (slowest request 42.8 s) and 11.8 ms with a pool of 30.

- **The relay.** Sending a batch in one go (instead of one event and one acknowledgement at a time) and starting the
  next batch at once while batches come back full took the backlog from 22,845 to about 220, which is the burst
  every run starts with; it keeps up with the several hundred events a second this load produces. Isolated, a
  backlog of 3,000 events cleared at 76 events/s before and in a few seconds after (`OutboxThroughputIntegrationTest`
  fails below 250/s).
- **The likes races.** Twelve simultaneous likes of one post by one user used to answer 500 to nine of them; now
  exactly one succeeds and the rest get 409 (and likewise 404 for unlikes). No server error in any of the five runs.
- **The pool.** With ten connections the result swung between 28 and 356 ms for the same settings, with up to 191
  requests queueing for a connection; with thirty it stayed between 11.8 and 18.8 ms. The default is now 30
  (`INSTAKLON_DB_POOL_SIZE`). Postgres allows 100 connections by default, so with several instances keep
  instances times pool size below that. Three of the five thirty-connection results are from single runs and one run
  still queued 86 requests briefly, so this is a better setting, not the end of the question.
- CPU peaked at 28 to 31% in every run: on this machine the limit was the database pool and the background
  machinery, not the processor.

## Caveats

- The runs after the fixes are few (two or three per setting). They show a clear difference, not a precise figure.
- Everything shared one machine, so each service competed with the load generator for CPU.
- The data set is small (100 posts, 50 users). Query times will change as the tables grow; the baseline says nothing
  about that.
- One API instance. Nothing here says how it behaves with several.
- Requests with a status the script treats as normal (liking something already liked answers 409, taking back a like
  that is not there answers 404) are declared as expected in the script; every other 4xx and every 5xx counts as a
  failure.
- Images are tiny (`k6/assets/test.png`); uploads of real photos would cost more.

## Repeating it

Run the commands above against the same commit and compare the results table. When the structure of the system
changes, run it again and add a new section to this file rather than editing the numbers above.
