# v4: media-service

| | |
|---|---|
| Version | `v4` |
| Measured commit | `0db09ab` (`main` after [#83](https://github.com/yusufguc/monolith-to-microservices/pull/83)); the benchmark and report PR only adds `bench/results/` and documents |
| Date | 2026-12-02 |
| Services | 5 applications: api-gateway + monolith + moderation-service + notification-service + media-service (plus Postgres, Kafka, Redis, Garage, NSFW model) |
| Results | [`bench/results/v4/`](https://github.com/yusufguc/monolith-to-microservices/tree/main/bench/results/v4/) |

v4 moves photos out of the monolith into `services/media-service` ([ADR-0014](../adr/0014-media-service.md)) and adds the first
synchronous call between services: gRPC with a deadline and a circuit breaker on every call. The measurement uses the same
harness and traffic as [v0](v0-monolith.md), [v1](v1-moderation-service.md), [v2](v2-api-gateway.md) and
[v3](v3-notification-service.md), with one change that matters for reading every memory number: the application now has
**3 GiB with swap off**, where v0 to v3 had 2 GiB of RAM plus as much swap ([ADR-0015](../adr/0015-memory-budget-without-swap.md),
[ADR-0016](../adr/0016-memory-budget-3-gib.md)). The budget is split five ways: monolith 2.0 CPUs / 800 MiB, api-gateway
0.75 / 400, moderation-service 0.25 / 470, notification-service 0.5 / 410 and media-service 0.5 / 460.

## Prediction (written before measuring)

Written before any v4 measurement, in [ADR-0014](../adr/0014-media-service.md) under "Prediction (checked in step 7)",
commit `f435a9d` (2026-11-27, [#75](https://github.com/yusufguc/monolith-to-microservices/pull/75)). Quoted here unchanged:

> Mixed p95 14 to 16 ms (v3: 12), upload to published p50 680 to 750 ms (v3: 665), like to notification unchanged,
> stress p95 worse (1,300 to 1,600 ms; v3: 1,229), memory +200 to +300 MiB. Risk: media-service may not fit 256 MiB.

| metric | v3 | predicted for v4 |
|---|---:|---|
| mixed latency p95 at 150 it/s | 12 ms | **14 to 16 ms** |
| upload to published p50 | 665 ms | **680 to 750 ms** |
| like to notification p50 | 415 ms | **unchanged** |
| stress p95 (1,500 it/s) | 1,229 ms | **worse, 1,300 to 1,600 ms** |
| memory | 2,547 MiB (all containers) | **+200 to +300 MiB** |

Risk, not a number: media-service may not fit in 256 MiB. The prediction table above is the one in the ADR; it was not
changed after any run.

## Pull requests

| PR | What it did |
|---|---|
| [#75](https://github.com/yusufguc/monolith-to-microservices/pull/75) | media-service in shadow mode and the gRPC contract (`media.proto`: `Download`, `GetSignedUrls`, `CheckOwner`), with a read-only Garage key ([ADR-0014](../adr/0014-media-service.md)) |
| [#76](https://github.com/yusufguc/monolith-to-microservices/pull/76) | Ownership copy: `post-uploaded` carries the thumbnail key, a one-time `media-imports` export (V23), a unique `posts.media_key` (V24); media-service records who owns each photo |
| [#77](https://github.com/yusufguc/monolith-to-microservices/pull/77) | Memory budget without swap ([ADR-0015](../adr/0015-memory-budget-without-swap.md)) |
| [#78](https://github.com/yusufguc/monolith-to-microservices/pull/78) | Memory budget of 3 GiB ([ADR-0016](../adr/0016-memory-budget-3-gib.md)) |
| [#79](https://github.com/yusufguc/monolith-to-microservices/pull/79) | moderation-service downloads photos over gRPC with a circuit breaker and has no Garage key; an outage is skipped, not dead-lettered |
| [#80](https://github.com/yusufguc/monolith-to-microservices/pull/80) | The monolith gets signed URLs over gRPC, one call per page; with media-service down the page answers 200 without images |
| [#81](https://github.com/yusufguc/monolith-to-microservices/pull/81) | Two-step upload: the photo goes to media-service, the post is created from its key after `CheckOwner` (fail-closed) |
| [#82](https://github.com/yusufguc/monolith-to-microservices/pull/82) | The monolith's media code is deleted; media-service cleans up what was never posted (`claimed_at`) |
| [#83](https://github.com/yusufguc/monolith-to-microservices/pull/83) | Fixes from the end-of-version review (below) |
| this PR | The benchmark with the five-way budget split, this report and the explainer |

## Step-by-step explainer

[`v4-media-service.explainer.html`](https://yusufguc.github.io/monolith-to-microservices/versions/v4-media-service.explainer.html) follows one photo through the migration steps (shadow
service and contract, ownership copy, memory budget, moderation and the monolith over gRPC, the two-step upload, deletion
of the old code, the end-of-version review) and then the benchmark and the outage run, in 22 animated steps on one diagram.
It is a single self-contained file in Turkish and English (the buttons at the top switch); download it or open it from a
clone in any browser. `#en-18` at the end of the address opens step 18 in English.

![Step 2 of the explainer: the service exists, nobody calls it](img/v4-step-2.png)

## Architecture

```mermaid
flowchart LR
  U["Browser<br/>React SPA"] -->|":8080"| GW["api-gateway<br/>(0.75 CPUs, 400 MiB)"]
  GW -->|"/api/**"| APP
  GW -->|"/api/admin/moderation/**"| MOD
  GW -->|"/api/notifications/**"| NOTIF
  GW -->|"/api/media/**"| MEDIA
  subgraph APP["InstaKlon monolith (2.0 CPUs, 800 MiB)"]
    direction TB
    A1["user, post, feed, engagement"]
    A2["notification producer, outbox relay"]
    A3["apply verdicts and review decisions"]
    A4["CheckOwner and GetSignedUrls clients"]
  end
  subgraph MOD["moderation-service (0.25 CPUs, 470 MiB)"]
    direction TB
    M1["post-uploaded consumer, Download client"]
    M2["admin review queue, outbox relay"]
  end
  subgraph NOTIF["notification-service (0.5 CPUs, 410 MiB)"]
    direction TB
    N1["notifications, user-events, notification-imports consumers"]
    N2["notifications API"]
  end
  subgraph MEDIA["media-service (0.5 CPUs, 460 MiB)"]
    direction TB
    S1["upload API :8085"]
    S2["gRPC :9085: Download, GetSignedUrls, CheckOwner"]
    S3["media-imports and post-uploaded consumers, cleanup"]
  end
  APP --> PG[("PostgreSQL<br/>instaklon")]
  MOD --> PG2[("PostgreSQL<br/>moderation")]
  NOTIF --> PG3[("PostgreSQL<br/>notification")]
  MEDIA --> PG4[("PostgreSQL<br/>media")]
  MEDIA --> G[("Garage S3")]
  A4 ==>|"gRPC, deadline + circuit breaker"| S2
  M1 ==>|"gRPC, deadline + circuit breaker"| S2
  A2 -.->|"post-uploaded, notifications, user-events, notification-imports, media-imports"| K{{"Kafka"}}
  K -.->|"post-uploaded"| M1
  K -.->|"notifications, user-events, notification-imports"| N1
  K -.->|"post-uploaded, media-imports"| S3
  M2 -.->|"post-moderated, post-reviewed"| K
  K -.->|"post-moderated, post-reviewed"| A3
```

What moved: the photo upload, the thumbnail, the signing of URLs, the download for the model, the cleanup of unposted
uploads and the only Garage key. What did not: the post itself (caption, status, feed queries stay in the monolith, which
still writes the `post-uploaded` event to its outbox). What is new: two synchronous gRPC calls from the monolith
(`GetSignedUrls` for every page of posts, `CheckOwner` before a post is saved) and one from moderation-service
(`Download`), each with its own deadline and circuit breaker.

## Quality

| | v0 | v1 | v2 | v3 | v4 |
|---|---:|---:|---:|---:|---:|
| Backend tests | 262, 0 failures | 315, 0 failures (CI) | 436, 0 failures (local) | 487, 0 failures (local) | **600, 0 failures (local run on the fix branch of #83)** |
| Frontend tests | n/a | n/a | 323 | 323, 0 failures (vitest, 27 files) | **327, 0 failures (vitest, run on this branch)** |
| CI `test` job | 4 min 39 s | 5 min 06 s | not measured | 7 min 43 s | **8 min 45 s** (CI run 46921669785, [#83](https://github.com/yusufguc/monolith-to-microservices/pull/83); the job, not the workflow) |
| Backend coverage | 92.1% lines | not re-measured | not re-measured | not re-measured | not re-measured |

The 600 backend tests ran locally on the fix branch of #83, all green; this PR changes only `bench/`, documents and
results. Their split by module was not recorded.

## End-of-version review

New from v4. Before measuring, the whole v3 to v4 diff was reviewed read-only by a second, independent reviewer, in four
narrow parts: security, data loss, failure paths, and resources and configuration. Every finding was verified by hand
before anything was changed. Found and fixed in [#83](https://github.com/yusufguc/monolith-to-microservices/pull/83), before the
measured runs:

1. **Critical: the orphan cleanup could delete the photo of a post created while a cleanup pass was running.** The second
   loop deleted files without checking again. The race test hid it by passing an empty listing; with a real listing the old
   cleaner was verified to fail the race tests.
2. **A 938 KB, 1200 x 50,000 JPEG exhausted media-service's 128 MiB heap** (OutOfMemoryError, answered 500). The thumbnail
   decode now follows the longer side, at most 4 million pixels, and an image over 50 megapixels is refused with 400.
   Verified live: 400 in 0.05 s; three 48 MP strips at once peak at 361 of 460 MiB.
3. moderation-service did not reset the gRPC reconnect backoff when its breaker went half-open (the monolith did).
4. The gRPC channels were not force-closed on shutdown.

Checked and found nothing: a user cannot post with another user's `mediaKey` nor tell whether a key exists (the same 400
body for "someone else's" and "missing", verified live); uploads need a valid token (401 without one or with a bad one, also
directly on `:8085`).

Known limits, written down and not fixed:

- A server error from media-service (`UNKNOWN`, `INTERNAL`) sends the moderation event to the dead-letter topic (the
  sweeper still asks again for a post that stays PENDING).
- A media outage longer than the sweeper's 12 attempts leaves posts PENDING (the same as for NudeNet since v1).
- media-service's ports are published on `127.0.0.1` only; gRPC is unauthenticated on the internal network.
- Posts from before v4 rely on the one-time `media-imports` export (0 difference verified in #76).

## Harness changes for this version

The harness had to learn about the fifth service, and about swap, before anything could be measured:

- **Swap off** (`c002632`): `memswap_limit` equals `mem_limit` for every application container, so a limit is a limit
  ([ADR-0015](../adr/0015-memory-budget-without-swap.md)).
- **Budget** (`adc5aa0`, `89ffb3c`): 4 CPUs and 3 GiB (3,072 MiB); monolith 2.0 CPUs / 800 MiB, api-gateway 0.75 / 400,
  moderation-service 0.25 / 470, notification-service 0.5 / 410, media-service 0.5 / 460. CPUs add up to 4.0, memory to
  2,540 MiB; the rest is kept for v5. `meta.json` records the limits.
- **Own database.** `media_bench`, dropped and recreated with the other three bench databases before every run.
- **Garage.** Only media-service has a key (read and write, never owner); the monolith's and moderation-service's keys are
  gone from the harness.
- **Prometheus** scrapes `media-service:8095` (management port, not routed); `run.sh` and `aggregate.py` record its memory
  and CPU, and the application-budget sums include its container.
- **All 16 Kafka topics and 4 consumer groups are reset before every run, from one list.** `media-imports` and its `.DLT`
  are new; the groups are now `instaklon-moderation`, `moderation-service`, `notification-service` and `media-service`.
- **Upload in two requests.** The load test posts the photo to `POST /api/media` and then creates the post from the key;
  `upload_to_published` still starts at the first request, as in v3.
- **`pmset` is read to the end** (`12f604f`): a low-battery warning made `head` close the pipe and the script exit silently
  with status 141.
- All five application containers are restarted before every run.

## Load test

Same harness, data and traffic as v0 to v3 ([`bench/README.md`](https://github.com/yusufguc/monolith-to-microservices/blob/main/bench/README.md)). The differences, all intended:
the budget is split five ways with swap off (above), and an upload is two requests. Machine: the same MacBook (M4, Docker VM
10 CPUs / 7.6 GiB), on battery power the whole time (77% at the start, 16:22 UTC, 69% at the end, 17:06) with Low Power
Mode off and `caffeinate` on, as in v1 to v3, k6 v2.3.0. Results: `bench/results/v4/20261202-1622-0db09ab` (3 runs),
`...-stress` (1 run), `...-traced` (1 run), `...-outage` (1 run).

![Step 18 of the explainer: stress, the bottleneck moved to the gateway](img/v4-step-18.png)

### Results: expected load (peak 150 iterations/s)

| metric | v3 median | v4 median | v4 run 1 | run 2 | run 3 |
|---|---:|---:|---:|---:|---:|
| latency p50 / p95 / p99 (ms) | 3 / 12 / 26 | **3 / 11 / 20** | 3 / 12 / 23 | 3 / 11 / 20 | 3 / 11 / 20 |
| error rate | 0.00% | **0.00%** | 0.00% | 0.00% | 0.00% |
| 429 responses | 0 | **0** | 0 | 0 | 0 |
| requests (mixed) | 17,498 | 17,493 | 17,529 | 17,493 | 17,320 |
| upload to published p50 / p95 (ms) | 665 / 1,061 | **673 / 1,078** | 676 / 1,074 | 673 / 1,078 | 672 / 1,078 |
| like to notification p50 / p95 (ms) | 415 / 644 | **415 / 639** | 416 / 639 | 415 / 640 | 414 / 635 |
| pipeline timeouts | 0 | **0** | 0 | 0 | 0 |
| application memory, max, summed (MiB) | 1,766 | **1,901** | 1,903 | 1,901 | 1,879 |
| gateway / monolith / moderation / notification / media memory (MiB) | 333 / 663 / 512 / 256 / n/a | 276 / 509 / 398 / 362 / **345** | 274 / 523 / 401 / 361 / 345 | 276 / 509 / 398 / 363 / 358 | 277 / 508 / 394 / 362 / 343 |
| application CPU, max, summed (cores) | 1.7 | **1.22** | 1.22 | 1.20 | 1.51 |
| gateway / monolith / moderation / notification / media CPU (cores) | 0.57 / 1.07 / 0.17 / 0.41 / n/a | 0.40 / 1.03 / 0.16 / 0.28 / **0.50** | 0.40 / 1.03 / 0.16 / 0.38 / 0.46 | 0.32 / 1.04 / 0.15 / 0.28 / 0.51 | 0.54 / 1.01 / 0.16 / 0.19 / 0.50 |
| all containers memory, max (MiB) | 2,547 | **3,341** | 3,345 | 3,341 | 3,318 |
| JVM heap, max (MiB): monolith / moderation / notification | 109 / 83 / 68 | 102 / 80 / 64 | 100 / 79 / 64 | 102 / 81 / 64 | 102 / 80 / 64 |
| requests waiting for a DB connection, max | 0 | **0** | 0 | 0 | 0 |
| outbox backlog, max (monolith / moderation-service) | 91 / 3 | 47 / 3 | 19 / 3 | 47 / 3 | 98 / 3 |

The memory columns of v3 and v4 are **not comparable**: v3 was measured with swap on and a 2 GiB budget, v4 with swap off and
3 GiB, so a v3 container at its limit (notification-service, 256 of 256 MiB) and a v4 container at 362 of 410 MiB say
different things. The per-service figures are the container-reported use (`docker stats`), which includes page cache. No
container was killed and none restarted in any run. The v4 media-service figures are the container's, not its JVM heap (the
summary has no heap figure for it).

### Results: stress (peak 1,500 iterations/s, one run)

| metric | v3 | v4 |
|---|---:|---:|
| requests (mixed) | 85,683 | 99,339 |
| error rate / 429 responses | 0.00% / 0 | 0.00% / 0 |
| latency p50 / p95 / p99 (ms) | 561 / 1,229 / 1,737 | **494 / 912 / 1,148** |
| upload to published p50 / p95 (ms) | 1,049 / 2,781 | 1,048 / 3,017 |
| like to notification p50 / p95 (ms) | 627 / 1,610 (0 timeouts) | 539 / 1,422 (0 timeouts) |
| monolith CPU, max | 2.46 of 2.25 cores (at its cap) | **1.68 of 2.0 cores (not at its cap)** |
| gateway CPU, max | 0.88 of 0.75 | **0.81 of 0.75** |
| moderation-service / notification-service CPU, max | 0.17 of 0.5 / 0.49 of 0.5 | 0.12 of 0.25 / 0.51 of 0.5 |
| media-service CPU, max | n/a | 0.50 of 0.5 |
| application memory, max (MiB) | 1,993 | 2,064 |
| requests waiting for a DB connection, max | 159 | 0 |
| iterations k6 dropped | 62,154 of 137,521 (45%) | **50,589 of 137,520 (37%)** |

One run; k6 exited with 99 (a latency threshold failed), recorded, not hidden. Nothing failed, it only got slow: no errors,
no 429, no pipeline timeouts. The bottleneck is no longer the monolith: it used 1.68 of its 2.0 cores, while the gateway
(0.81 of 0.75), media-service (0.50 of 0.5) and notification-service (0.51 of 0.5) were at their caps. Why the monolith
stopped being the limit was **not verified**. Candidates: the monolith no longer signs URLs or makes thumbnails (media-service
does), swap is off, and the memory budget is larger. No run separates them.

![Step 19 of the explainer: memory, not comparable](img/v4-step-19.png)

### Cost of tracing (one run, `--traced`)

| metric (expected load) | untraced, median of 3 | traced, 1 run |
|---|---:|---:|
| latency p50 / p95 / p99 (ms) | 3 / 11 / 20 | **4 / 14 / 42** |
| upload to published p50 / p95 (ms) | 673 / 1,078 | 832 / 1,081 |
| like to notification p50 / p95 (ms) | 415 / 639 | 417 / 640 |
| application memory, max, summed (MiB) | 1,901 | 1,971 (+70) |
| Jaeger, outside the app budget | n/a | 500.8 of 512 MiB, 0.02 core |

Tracing is visible again, as in v3 (p95 21 and p99 118 there; 14 and 42 here), and the traced upload p50 is 832 against 673
ms. It is one run each time, so it is not a measured cost, and it was not investigated. Jaeger is again close to its memory
limit and may have dropped data.

### Outage run (media-service stopped, one run)

Normal load (the expected-load profile), with media-service stopped for about 70 seconds in the middle of the run
(`bench/results/v4/20261202-1659-0db09ab-outage`, label `v4-outage`; k6 started 17:01:49 UTC). The stop, the start and a
probe every 5 seconds were done outside `run.sh`; the probe's output is in `outage-probe.log` next to the results (the
probe script itself is not in the repository).

![Step 20 of the explainer: the outage run](img/v4-step-20.png)

| time (UTC) | event |
|---|---|
| 17:02:46 | media-service stopped; the `media-signed-urls` circuit goes CLOSED to OPEN in the same second |
| 17:02:46 to 17:03:58 | every 5 s: feed (`GET /api/discover`) 200 with 0 of 10 images; `POST /api/media` 503; `POST /api/posts` 503 (`CheckOwner`, fail-closed) |
| 17:03:35 | the `media-check-owner` circuit opens |
| 17:03:58 | media-service started; healthy at 17:04:16 |
| 17:04:15 to 17:05:20 | 124 `DEADLINE_EXCEEDED` on `GetSignedUrls`; `media-signed-urls` closes at 17:04:31 and reopens within a second four times, until 17:05:15 |
| 17:04:30 | the `media-check-owner` circuit closes |

| metric (normal load) | v4 normal, median of 3 | v4 outage run |
|---|---:|---:|
| mixed error rate | 0.00% | **0.00%** |
| mixed latency p50 / p95 / p99 (ms) | 3 / 11 / 20 | 3 / 17 / 284 |
| upload to published p50 / p95 (ms) | 673 / 1,078 | 836 / 1,242 |
| upload timeouts | 0 | **103** |
| like to notification p50 / p95 (ms) | 415 / 639 | 414 / 642 |

What it shows:

- **The pages kept answering.** The mixed error rate stayed 0.00%; the feed answered 200 without images for the whole outage.
- **Posting failed closed.** The 103 uploads that failed are counted as upload timeouts (the upload pipeline runs at 1 per
  second): that is the 104 seconds from the stop until the `media-check-owner` circuit closed at 17:04:30, not a count of
  lost data. With no `CheckOwner` answer no post was saved.
- **Nothing was lost.** After the run: PENDING 0, PUBLISHED 267, REJECTED 0, `post-uploaded.DLT` 0 messages.
  moderation-service skipped 0 posts: no new post could be created while media was down, so it had nothing to fetch.
  media-service had 0 restarts and no OOM.
- **Recovery was not clean.** After media-service was healthy, feeds still came without images for about a minute. A cold
  (not yet JIT-warmed) media-service answers `GetSignedUrls` slower than the 300 ms deadline, so the circuit reopened
  four times. This is an open issue for v5 and was not fixed: warm media-service up before it is marked ready, or give
  the half-open probes a longer deadline.

### Prediction against result

| prediction | result | verdict |
|---|---|---|
| mixed p95 14 to 16 ms | 11 ms (runs 12, 11, 11); p99 20 (v3: 26) | **miss, better than predicted** |
| upload to published p50 680 to 750 ms | 673 ms (runs 676, 673, 672); p95 1,078 | **miss, by 7 ms below the range** (faster than predicted, but +8 ms against v3's 665) |
| like to notification unchanged | p50 415 ms (v3: 415), p95 639 (v3: 644) | hit |
| stress p95 worse, 1,300 to 1,600 ms | 912 ms (v3: 1,229); 37% of iterations dropped (v3: 45%) | **miss, better than predicted** |
| memory +200 to +300 MiB | application containers 1,901 vs 1,766 MiB (+135); all containers 3,341 vs 2,547 (+794) | **cannot be compared** (see below) |
| risk: media-service may not fit 256 MiB | it did not: killed by the OOM killer at 272 MiB (three times, with swap off), the budget became 3 GiB ([ADR-0016](../adr/0016-memory-budget-3-gib.md)) and media-service 460 MiB after 9 MB photos (ADR-0016 addendum) | **came true** |

Three predictions missed, two of them by being better. Why p95 and stress turned out better was not tested. The monolith
has less to do (no thumbnails, no signing, no photo bytes) and sits at 2.0 CPUs instead of 2.25, but no run isolates that
from swap being off or the larger memory budget, so these are hypotheses. The upload p50 miss is small: the path now has
an extra request and an extra gRPC question, which fits a few milliseconds more than v3, but the prediction was a few
milliseconds too high.

**The memory row cannot be compared.** The prediction assumed v3's setting: a limit with swap on, 2 GiB for the application.
v0 to v3 were measured with `mem_limit` and no `memswap_limit`, so every limit was RAM plus as much swap
([ADR-0015](../adr/0015-memory-budget-without-swap.md)); v4 was measured with swap off and 3 GiB
([ADR-0016](../adr/0016-memory-budget-3-gib.md)). The +135 MiB for the application containers and the +794 MiB for all
containers mix the new service with the new setting, and v0 to v3 were not re-measured with swap off, so the cost of the
fifth service in memory is not known from these numbers. What can be said: with swap off and 3 GiB nothing was killed or
restarted, and the peak per container at expected load was 509 of 800 MiB (monolith), 345 of 460 (media-service), 362 of 410
(notification-service), 398 of 470 (moderation-service) and 276 of 400 (api-gateway).

## What got better and what got worse

Better:

- Photos have an owner: their own service, database and Garage key. The monolith holds neither a photo's bytes nor a
  Garage key, and its media code is deleted.
- The first synchronous call in the system has a deadline and a circuit breaker on every call, and what happens when it
  fails is decided and measured: the feed answers without images, uploading and posting answer 503, moderation skips and
  asks again, and nothing was lost in the outage run.
- Ownership is checked before a post exists (fail-closed), and "not yours" cannot be told from "does not exist".
- The end-of-version review found a critical data-loss race and a memory exhaustion before they were measured or shipped.
- Request latency and stress capacity were better than predicted: p95 11 ms, stress p95 912 ms with 37% of iterations
  dropped; the notification path was unchanged (p50 415 ms).
- The memory budget is now what it says (swap off), which v0 to v3 had not been.

Worse:

- One more service to run and keep in step, and a synchronous dependency: the feed now needs a second service at request
  time (degraded without it), and a post cannot be created while it is down.
- An upload is two requests and a gRPC call; upload to published p50 is 673 ms, 8 ms more than v3.
- Memory is 3 GiB with swap off instead of 2 GiB with swap on, and the old numbers cannot be compared with the new ones.
- After an outage the images were missing for about a minute longer than the outage itself (cold service, open issue).
- Ownership lives in two databases (the monolith's `posts` and media-service's `media_objects`), linked by an event.

## Open issues

- **A cold media-service is slower than the 300 ms deadline.** After the outage, feeds came without images for about a
  minute (124 `DEADLINE_EXCEEDED`, the circuit reopened four times). Warm it up before it is marked ready or give half-open
  probes a longer deadline. For v5; not fixed.
- **Why stress got better is unexplained.** The bottleneck moved from the monolith to the gateway; the cause was not
  verified, and neither was why mixed p95 came out better than predicted.
- **v0 to v3 were not re-measured with swap off**, so memory cannot be compared across the swap change.
- **The known limits of the review** (above): a server error from media sends the moderation event to the dead-letter
  topic; an outage longer than the sweeper's 12 attempts leaves posts PENDING; gRPC is unauthenticated on the internal
  network.
- **The traced run was slower again** (p95 14, p99 42 against 11 and 20; one run, not investigated) and Jaeger was at 500.8
  of 512 MiB.
- moderation-service uses 0.12 of its 0.25 CPU at stress while the gateway and media-service are at their caps: the budget
  split is still a guess.

## Limits of these numbers

- One laptop, no network between client and server; load generator and system under test share the machine.
- Power: on battery with Low Power Mode off (recorded in `meta.json`), 77% at the start and 69% at the end, `caffeinate`
  on; v1 to v3 were also on battery.
- Stress, the traced run and the outage run are single runs; the 3-run median is only for the expected-load table.
- The small data set (100 posts, 50 users) and one partition per topic. The monolith's copy of existing photos (V23) is
  empty in a fresh benchmark database, so the import path is covered by tests, not by the numbers. The benchmark uploads one
  small sample image; photos of 9 MB were tested separately when the memory budget was set (ADR-0016), not in these runs.
- The memory numbers of v4 are not comparable with v0 to v3 (swap and budget, above).
- The prediction was committed before any v4 measurement (`f435a9d`, in ADR-0014) and not changed.
- The outage run is one run with one stop of about 70 seconds; its probe script is not in the repository, only its output.

## Reproduce

```
bench/run.sh v4                     # 3 runs, about 25 minutes, clean git tree required
bench/run.sh v4 --stress --runs 1
bench/run.sh v4 --traced --runs 1
```

The outage run is a normal-load run of the harness (version label `v4-outage`) in which media-service was stopped and
started again in the middle, for about 70 seconds (the times are in the table above). `run.sh` has no outage mode, so the
stop, the start and the probe were done outside it; only the probe's output is kept, in
`bench/results/v4/20261202-1659-0db09ab-outage/outage-probe.log`.

Needs Docker (with the `eclipse-temurin:21-jdk` and `-jre` images available), `k6` and `python3`; see
[`bench/README.md`](https://github.com/yusufguc/monolith-to-microservices/blob/main/bench/README.md). The container names, ports and budget are in `bench/compose.bench.yml`.
