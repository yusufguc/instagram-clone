# v5: identity-service and core-service

| | |
|---|---|
| Version | `v5` |
| Measured commit | `e694d9b` = `main` `ff0a403` (after [#93](https://github.com/yusufguc/monolith-to-microservices/pull/93)) plus one commit that only changes `bench/run.sh`; the application code is identical to `ff0a403`. The rebase merge of [#94](https://github.com/yusufguc/monolith-to-microservices/pull/94) made `e694d9b` into `ad53ad3` on `main` (the same tree); the result folders keep the name of the commit that was run. The benchmark and report PR only adds `bench/results/` and documents |
| Date | 2026-12-06 |
| Services | 6 applications: api-gateway + core-service (the former monolith) + moderation-service + notification-service + media-service + identity-service (plus Postgres, Kafka, Redis, Garage, NSFW model) |
| Results | [`bench/results/v5/`](https://github.com/yusufguc/monolith-to-microservices/tree/main/bench/results/v5/) |

v5 is the last split of the plan. Accounts leave the monolith for `services/identity-service` ([ADR-0017](../adr/0017-identity-service.md)):
registration, sign-in, refresh-token rotation, the RS256 signing key and the key set (JWKS) that every other service reads.
What is left of the monolith is renamed core-service. The same RSA key with the same `kid` moved, and so did the refresh
tokens and their secret, so nobody had to sign in again. core-service keeps the social profile (user id, `is_private`, creation
date and a copy of the username fed by `user-events`) and no longer has foreign keys to `users`, because a new account reaches
it a few hundred milliseconds after registration. The measurement uses the same harness and traffic as [v0](v0-monolith.md),
[v1](v1-moderation-service.md), [v2](v2-api-gateway.md), [v3](v3-notification-service.md) and [v4](v4-media-service.md). The
application has 4 CPUs and 3 GiB with swap off, as in v4, split six ways: api-gateway 0.75 CPUs / 400 MiB, core-service
1.75 / 800, moderation-service 0.25 / 470, notification-service 0.5 / 410, media-service 0.5 / 460 and identity-service
0.25 / 448 (`bench/compose.bench.yml`, recorded in each `meta.json`). The CPUs add up to 4.0 and the memory to 2,988 of 3,072
MiB ([ADR-0017](../adr/0017-identity-service.md), "Budget for v5"); identity-service's 0.25 CPU came from the monolith (2.0 to
1.75), and its 448 MiB is the measured peak (401.4 MiB) plus about 10%, by the method of [ADR-0016](../adr/0016-memory-budget-3-gib.md).

## Prediction (written before measuring)

Written before any v5 measurement, in [ADR-0017](../adr/0017-identity-service.md) under "Prediction (checked in step 7)",
commit `25be5b6` (2026-12-03, [#86](https://github.com/yusufguc/monolith-to-microservices/pull/86)). Quoted here unchanged:

> Normal load p95 11 → 11–13 ms, upload → published and like → notification unchanged, stress p95 912 → 900–1,100 ms,
> all containers +300–400 MiB, registration → visible in core p50 300–700 ms, switch outage ≤ 30 s with nobody signed
> out.

| metric | v4 | predicted for v5 |
|---|---:|---|
| mixed latency p95 at 150 it/s | 11 ms | **11 to 13 ms** |
| upload to published p50 | 673 ms | **unchanged** |
| like to notification p50 | 415 ms | **unchanged** |
| stress p95 (1,500 it/s) | 912 ms | **900 to 1,100 ms** |
| memory, all containers | 3,341 MiB | **+300 to +400 MiB** |
| registration to visible in core, p50 | n/a | **300 to 700 ms** |
| switch outage | n/a | **at most 30 s, nobody signed out** |

The prediction table above is the one in the ADR; it was not changed after any run.

## Pull requests

| PR | What it did |
|---|---|
| [#86](https://github.com/yusufguc/monolith-to-microservices/pull/86) | identity-service in shadow mode (no traffic) and [ADR-0017](../adr/0017-identity-service.md), with the prediction (step 1) |
| [#87](https://github.com/yusufguc/monolith-to-microservices/pull/87) | identity's auth API (register, sign in, refresh, sign out), the key set, the sign-in limits and `user-events` (step 2) |
| [#88](https://github.com/yusufguc/monolith-to-microservices/pull/88) | core learns users from `user-events`, drops the foreign keys to `users` and verifies tokens through the key set (step 3) |
| [#89](https://github.com/yusufguc/monolith-to-microservices/pull/89) | Dormant preparation of the switch: one persistent signing key, the auth freeze, the export and the import, a parity script (step 4a) |
| [#90](https://github.com/yusufguc/monolith-to-microservices/pull/90) | The switch: gateway route to identity-service, key set, frozen monolith, switch script and rehearsal (step 4b) |
| [#91](https://github.com/yusufguc/monolith-to-microservices/pull/91) | The monolith's account code and columns are removed, the point of no return (step 5) |
| [#92](https://github.com/yusufguc/monolith-to-microservices/pull/92) | The monolith is renamed core-service (step 6) |
| [#93](https://github.com/yusufguc/monolith-to-microservices/pull/93) | Fixes from the end-of-version review (below) |
| [#94](https://github.com/yusufguc/monolith-to-microservices/pull/94) | The benchmark, this report and the explainer |

## Step-by-step explainer

[`v5-identity-service.explainer.html`](https://yusufguc.github.io/monolith-to-microservices/versions/v5-identity-service.explainer.html) follows one account through the migration steps
(why accounts move and what stays, the shadow service and its API, core learning users from `user-events`, the switch, the
deletion of the old code, the rename, the end-of-version review) and then the benchmark, the outage run and the prediction
table, in 22 animated steps on one diagram. It is a single self-contained file in Turkish and English (the buttons at the
top switch); download it or open it from a clone in any browser. `#en-21` at the end of the address opens step 21 in English.

![Step 5 of the explainer: core learns users from user-events](img/v5-step-5.png)

## Architecture

```mermaid
flowchart LR
  U["Browser<br/>React SPA"] -->|":8080"| GW["api-gateway<br/>(0.75 CPUs, 400 MiB)"]
  GW -->|"/api/auth/**"| ID
  GW -->|"/api/**"| APP
  GW -->|"/api/admin/moderation/**"| MOD
  GW -->|"/api/notifications/**"| NOTIF
  GW -->|"/api/media/**"| MEDIA
  subgraph ID["identity-service (0.25 CPUs, 448 MiB)"]
    direction TB
    I1["register, sign in, refresh, sign out"]
    I2["signing key, key set (JWKS), sign-in limits"]
    I3["user-events producer (outbox)"]
  end
  subgraph APP["core-service (1.75 CPUs, 800 MiB)"]
    direction TB
    A1["user profile, post, feed, engagement"]
    A2["notification producer, outbox relay"]
    A3["apply verdicts and review decisions"]
    A4["CheckOwner and GetSignedUrls clients"]
    A5["user-events consumer (username copy)"]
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
  ID --> PG5[("PostgreSQL<br/>identity")]
  ID --> R[("Redis")]
  APP --> PG[("PostgreSQL<br/>instaklon")]
  MOD --> PG2[("PostgreSQL<br/>moderation")]
  NOTIF --> PG3[("PostgreSQL<br/>notification")]
  MEDIA --> PG4[("PostgreSQL<br/>media")]
  MEDIA --> G[("Garage S3")]
  I2 -.->|"key set, fetched and cached"| GW
  I2 -.->|"key set"| APP
  A4 ==>|"gRPC, deadline + circuit breaker"| S2
  M1 ==>|"gRPC, deadline + circuit breaker"| S2
  I3 -.->|"user-events"| K{{"Kafka"}}
  K -.->|"user-events"| A5
  K -.->|"user-events"| N1
  A2 -.->|"post-uploaded, notifications, notification-imports, media-imports"| K
  K -.->|"post-uploaded"| M1
  K -.->|"notifications, notification-imports"| N1
  K -.->|"post-uploaded, media-imports"| S3
  M2 -.->|"post-moderated, post-reviewed"| K
  K -.->|"post-moderated, post-reviewed"| A3
```

What moved: registration, sign-in, refresh-token rotation, the signing key, the key set, the sign-in limits and the
`user-events` producer. What did not: privacy (`is_private`) stays in core-service, because the follow rules and every feed
read depend on it. `/api/users/me` stays in core-service too; the email and the role come from the access token. What is new:
every service verifies tokens against identity's key set (the gateway and core-service keep the last key set they fetched);
core-service and notification-service copy usernames from `user-events`, which identity now produces; and a new account is
briefly unknown to core-service, so core's tables have no foreign keys to `users` and a post by an author whose copy has not
arrived yet is refused with 503 (below). The database keeps its name `instaklon`, as do the Kafka consumer groups, the Java
package and the token issuer: renaming them would be a data or compatibility change, not a rename (ADR-0017, step 6).

## Quality

| | v0 | v1 | v2 | v3 | v4 | v5 |
|---|---:|---:|---:|---:|---:|---:|
| Backend tests | 262, 0 failures | 315, 0 failures (CI) | 436, 0 failures (local) | 487, 0 failures (local) | 600, 0 failures (local) | **699, 0 failures (local full run on the fix branch of #93)** |
| Frontend tests | n/a | n/a | 323 | 323, 0 failures (vitest, 27 files) | 327, 0 failures (vitest) | **not run for v5** (the frontend was untouched in #93; its CI job passed) |
| CI `test` job | 4 min 39 s | 5 min 06 s | not measured | 7 min 43 s | 8 min 45 s | **11 min 0 s** (CI run 47359639223, [#93](https://github.com/yusufguc/monolith-to-microservices/pull/93); the job, not the workflow) |
| Backend coverage | 92.1% lines | not re-measured | not re-measured | not re-measured | not re-measured | not re-measured |

The 699 backend tests split by module as events 19, outbox 26, core-service 295, moderation 55, notification 37, media 78,
identity 116 and gateway 73 (the figures in the description of #93). The same job on the push to `main` after #93
(`ff0a403`, run 47366164314) took 10 min 24 s. This PR changes only `bench/`, documents and results.

## End-of-version review

As in v4, before measuring, the whole diff from the v4 release to `main` (`v4..main`) was reviewed read-only by a second,
independent reviewer. Every finding was verified against the code before anything was changed. Found and fixed in
[#93](https://github.com/yusufguc/monolith-to-microservices/pull/93), before the measured runs:

1. **identity: a rotated refresh token that is reused, and is not a retry of a lost reply, now revokes the whole chain, inside
   the 60-second grace window too.** Before, a thief who was two rotations ahead kept the session while the victim was signed
   out.
2. **outbox (core-service, notification-service and every consumer): a record that fails only because the database cannot be
   reached is retried without limit** (same back-off, capped at 10 s) instead of being dead-lettered after about 7 seconds. A
   user who registers while the database blinks now still reaches core-service. Other failures keep the bounded retries and the
   dead-letter topic.
3. **core: creating a post before the author's user row has arrived from `user-events` answers 503 with `Retry-After: 2`;**
   nothing is saved or claimed. Before, the post went to moderation without its author's name and waited for the sweeper.
4. **core: follow, approve and comment write their notification (outbox row) in the same transaction as the change.**
5. Setup: the infrastructure ports and the gateway are published on `127.0.0.1` only, CI also validates the benchmark compose
   overlay, the README and `bench/README.md` were brought up to v5, and identity-service's unused Kafka consumer settings were
   removed.

![Step 11 of the explainer: a reused refresh token now revokes the whole chain](img/v5-step-11.png)

Known limits, written down and not fixed, are under "Open issues" below.

## Harness changes for this version

- **identity-service is an application container of the harness** (`e694d9b`, the commit this report measures). From step 4a
  until this commit, `run.sh` did not rebuild, stop or reset identity-service, so a run could measure whatever identity image
  was built last, and keep its database connections across the reset. Runs made during the steps of v5 may therefore have
  measured an older identity image; those runs are **not part of this report and not in the repository**. For the final run
  the identity image was built from the measured tree (image created 2026-12-04T15:38:51Z from `e694d9b`, which the run reused
  unchanged).
- **Budget:** the six limits above; `meta.json` records them. The sums of the application budget include identity-service
  (`6e8baf1`).
- **Own database and ports.** identity-service has its own database `identity_bench`, owned by its own database user, dropped
  and recreated with the other four before every run; its ports (`8086`, management `8096`) are in the harness's list of
  ports that must be free.
- **Compose and CI** ([#93](https://github.com/yusufguc/monolith-to-microservices/pull/93)): infrastructure ports are published on
  `127.0.0.1` only, and CI validates the bench overlay (`docker compose ... config --quiet`). `bench/README.md` is up to date.
- **The renamed container.** `bench/aggregate.py` maps the old container name `instaklon-app` to `instaklon-core-service`, so
  v4's row and v5's row are one row.
- **The two probe scripts are kept next to their results** (`outage-probe.sh`, `register-probe.sh`); v4 kept only the output
  of its probe.

## Load test

Same harness, data and traffic as v0 to v4 ([`bench/README.md`](https://github.com/yusufguc/monolith-to-microservices/blob/main/bench/README.md)). The difference is the sixth
application service and the budget split above. Machine: the same MacBook (M4, Docker VM 10 CPUs / 7.6 GiB), **on battery
power** (`meta.json`: `Battery Power`, Low Power Mode off; the charge level was not recorded), k6 v2.3.0. Results, all of commit
`e694d9b`: `bench/results/v5/20261206-1243-e694d9b` (3 runs), `...-1305-e694d9b-stress` (3 runs; v4's stress was 1 run),
`...-1328-e694d9b-traced` (3 runs), `...-1351-e694d9b-outage` (1 run, with `outage-probe.log` and `outage-probe.sh`) and
`...-1401-e694d9b-register` (`register-probe.sh` and `register-probe.txt`).

### Results: expected load (peak 150 iterations/s)

| metric | v4 median | v5 median | v5 run 1 | run 2 | run 3 |
|---|---:|---:|---:|---:|---:|
| latency p50 / p95 / p99 (ms) | 3 / 11 / 20 | **4 / 16 / 81** | 4 / 17 / 104 | 4 / 16 / 81 | 4 / 13 / 29 |
| error rate | 0.00% | **0.00%** | 0.00% | 0.00% | 0.00% |
| 429 responses | 0 | **0** | 0 | 0 | 0 |
| requests (mixed) | 17,493 | 17,443 | 17,391 | 17,480 | 17,443 |
| upload to published p50 / p95 (ms) | 673 / 1,078 | **835 / 1,092** | 836 / 1,097 | 784 / 1,092 | 835 / 1,080 |
| like to notification p50 / p95 (ms) | 415 / 639 | **417 / 640** | 416 / 641 | 417 / 640 | 418 / 640 |
| pipeline timeouts | 0 | **0** | 0 | 0 | 0 |
| application memory, max, summed (MiB) | 1,901 | **2,292** | 2,350 | 2,292 | 2,282 |
| gateway / core / moderation / notification / media / identity memory (MiB) | 275.8 / 508.6 / 398.1 / 361.9 / 345 / n/a | 281.4 / 516 / 398 / 363.9 / 352.8 / **384.7** | 281.8 / 516 / 402.2 / 396.8 / 362.2 / 409.3 | 281.4 / 516.6 / 398 / 362.7 / 349.1 / 384.5 | 276.6 / 510.4 / 396.5 / 363.9 / 352.8 / 384.7 |
| application CPU, max, summed (cores) | 1.22 | **1.90** | 1.90 | 1.87 | 1.96 |
| gateway / core / moderation / notification / media / identity CPU (cores) | 0.40 / 1.03 / 0.16 / 0.28 / 0.50 / n/a | 0.54 / 0.85 / 0.15 / 0.41 / 0.50 / **0.26** | 0.60 / 0.79 / 0.15 / 0.43 / 0.50 / 0.27 | 0.49 / 0.85 / 0.17 / 0.40 / 0.49 / 0.25 | 0.54 / 0.98 / 0.13 / 0.41 / 0.50 / 0.26 |
| all containers memory, max (MiB) | 3,341 | **3,586** | 3,616 | 3,582 | 3,586 |
| JVM heap, max (MiB): core / moderation / notification | 102 / 80 / 64 | 98 / 79 / 64 | 100 / 79 / 64 | 98 / 80 / 64 | 97 / 79 / 64 |
| requests waiting for a DB connection, max | 0 | **0** | 0 | 0 | 0 |
| outbox backlog, max (core-service / moderation-service) | 47 / 3 | 59 / 3 | 59 / 3 | 109 / 4 | 22 / 2 |

The per-service figures are the container-reported use (`docker stats`), which includes page cache; the v5 identity-service
figure is the container's, not its JVM heap (the summary has no heap figure for it). The v4 application sum had five services
and the v5 sum has six, so the +391 MiB for the application containers includes identity-service's own 385 MiB. The other
five services moved by a few MiB each. All k6 thresholds passed in every run. No container was killed and none restarted
in any run. In the load test only the setup (the 50 registrations) calls identity-service; the measured scenarios use tokens
that already exist, so the latency above is not a measure of sign-in.

Mixed latency p95 is 16 ms against v4's 11, and p99 81 ms against 20; the three runs of p99 (104, 81, 29) differ more than
the median does. Upload to published p50 is 835 ms against 673, with one run at 784. Neither was investigated (see "Prediction
against result").

### Results: stress (peak 1,500 iterations/s, medians of 3)

| metric | v4 (1 run) | v5 median | v5 run 1 | run 2 | run 3 |
|---|---:|---:|---:|---:|---:|
| requests (mixed) | 99,339 | 100,196 | 100,196 | 111,455 | 99,527 |
| error rate / 429 responses | 0.00% / 0 | 0.00% / 0 | 0.00% / 0 | 0.00% / 0 | 0.00% / 0 |
| latency p50 / p95 / p99 (ms) | 494 / 912 / 1,148 | **474 / 899 / 1,120** | 490 / 899 / 1,120 | 406 / 749 / 953 | 474 / 929 / 1,296 |
| upload to published p50 / p95 (ms) | 1,048 / 3,017 | 912 / 2,915 | 1,016 / 2,915 | 877 / 2,574 | 912 / 2,960 |
| like to notification p50 / p95 (ms) | 539 / 1,422 | 574 / 1,486 | 504 / 1,510 | 574 / 1,360 | 614 / 1,486 |
| core-service CPU, max | 1.68 of 2.0 cores (not at its cap) | **1.84 of 1.75** | 1.75 | 1.84 | 1.97 |
| gateway CPU, max | 0.81 of 0.75 | **0.80 of 0.75** | 0.80 | 0.80 | 0.88 |
| media-service CPU, max | 0.50 of 0.5 | 0.51 of 0.5 | 0.51 | 0.51 | 0.51 |
| identity-service CPU, max | n/a | 0.26 of 0.25 | 0.26 | 0.25 | 0.27 |
| moderation-service / notification-service CPU, max | 0.12 of 0.25 / 0.51 of 0.5 | 0.17 of 0.25 / 0.30 of 0.5 | 0.17 / 0.29 | 0.11 / 0.30 | 0.22 / 0.31 |
| application memory, max (MiB) | 2,064 | 2,450 | 2,450 | 2,436 | 2,461 |
| all containers memory, max (MiB) | 2,933 | 3,345 | 3,343 | 3,345 | 3,367 |
| requests waiting for a DB connection, max | 0 | 19 | 19 | 22 | 17 |
| iterations k6 dropped | 50,589 of 137,520 (37%) | run values below | 49,496 of 137,522 (36.0%) | 39,856 of 137,519 (29.0%) | 50,234 of 137,520 (36.5%) |

k6 exited with 99 in all three runs (the threshold p95 below 500 ms failed in each, as it did in v4's one run), recorded, not
hidden. Nothing failed, it only got slow: no errors, no 429, no pipeline timeouts. The dropped iterations are k6's
`dropped_iterations` (its `iterations` count is what ran, so the planned number is the two added; the percentages are
computed from those two numbers). core-service (1.84 of its 1.75), the gateway (0.80 of 0.75), media-service (0.51 of 0.5) and
identity-service (0.26 of 0.25) were at or just over their caps (Docker's sampling can read a little above a cap, as in v3's
2.46 of 2.25); notification-service (0.30 of 0.5) and moderation-service (0.17 of 0.25) were not. Postgres peaked at 0.98
cores and the NSFW model at 2.05 of 2.0. The one difference from v4 in the table is core-service: it is at its cap again,
as before v4, after being below it there, and requests waited for a database connection (19 at most; none in v4). Why the
stress p95 is about the same as v4's although core-service has 0.25 CPU less was not tested. One run of v4 against three of
v5: the v5 runs alone range from p95 749 to 929 ms, which is wider than the difference to v4's 912.

![Step 18 of the explainer: stress, core-service at its cap](img/v5-step-18.png)

### Cost of tracing (3 runs, `--traced`)

| metric (expected load, medians of 3) | untraced | traced |
|---|---:|---:|
| latency p50 / p95 / p99 (ms) | 4 / 16 / 81 | 4 / 14 / 45 |
| upload to published p50 / p95 (ms) | 835 / 1,092 | 832 / 1,093 |
| like to notification p50 / p95 (ms) | 417 / 640 | 415 / 643 |
| application memory, max, summed (MiB) | 2,292 | 2,389 (+97) |
| all containers memory, max (MiB) | 3,586 | 3,261 (run 1: 3,666) |
| Jaeger, outside the app budget | n/a | 505.4 of 512 MiB, 0.16 core (run 1 only; not recorded in runs 2 and 3) |

This time tracing shows no cost in latency: the traced median is not worse than the untraced one (p95 14 against 16,
inside the untraced runs' own spread of 13 to 17). In v4 the traced run was slower (p95 14, p99 42 against 11 and 20; one run),
and in v3 p95 21 and p99 118. The application memory is +97 MiB with tracing on. The memory of all containers is lower in
the traced runs than the untraced median, which is not explained (the summary shows Kafka, Garage and Postgres lower, not
investigated). Jaeger is again close to its memory limit and may have dropped data.

### Outage run (identity-service stopped, one run)

Normal load (the expected-load profile), with identity-service stopped for 60 seconds in the middle of the run
(`bench/results/v5/20261206-1351-e694d9b-outage`, label `v5-outage`; the run was started by `run.sh`, the stop, the start and
the probe were done by `outage-probe.sh` next to it, outside `run.sh`). The probe registered a user, logged in once to get a
token, and then every round sent four requests with that existing token and cookie: login, refresh, `GET /api/feed` and
`GET /api/users/me`. A round takes about 9 seconds while sign-in fails (two requests wait for their 2-second timeout), about
5 seconds otherwise.

| time (UTC) | event |
|---|---|
| 13:55:49 | before: login 200, refresh 200, feed 200, `/api/users/me` 200 |
| 13:55:50 | identity-service stopped |
| 13:55:54 to 13:56:46 | seven rounds: login 503 after about 2.0 s each (2.004 to 2.014 s), refresh 503, **feed 200 and `/api/users/me` 200 with the existing token** |
| 13:56:52 | identity-service started (62 s after the stop) |
| 13:56:52 to 13:57:37 | while it starts: login 503 in 3 to 8 ms (0.0027 to 0.0082 s), refresh 503, feed 200, me 200 |
| 13:57:44 | identity-service healthy (52 s after the start) |
| 13:57:47 | first login after healthy: 200 in 2.38 s; then 0.15 to 0.41 s |
| 13:57:47 to 13:58:40 | refresh **401** in every round, feed 200, me 200 |

| metric (normal load) | v5 normal, median of 3 | v5 outage run |
|---|---:|---:|
| mixed error rate | 0.00% | **0.00%** |
| mixed latency p50 / p95 / p99 (ms) | 4 / 16 / 81 | 4 / 12 / 22 |
| upload to published p50 / p95 (ms) | 835 / 1,092 | 671 / 1,087 |
| upload timeouts | 0 | **0** |
| like to notification p50 / p95 (ms) | 417 / 640 | 414 / 636 |
| application memory, max, summed (MiB) | 2,292 | 2,260 |

What it shows:

- **Everything that already had a token kept working.** The feed and `/api/users/me` answered 200 for the whole outage and
  the k6 error rate stayed 0.00%. The gateway and core-service keep the key set they already fetched, so a token signed with
  a known key is still accepted. This says nothing about sign-in in the k6 load, which only calls identity-service in its
  setup; the probe is what shows sign-in.
- **Sign-in and refresh failed with 503 for the 62 seconds** (login after about 2.0 s each time, the gateway's timeout; the
  time of the refresh request was not recorded) and for the 52 seconds it took to start, then answered; 503 is "unreachable",
  which the frontend does not take for "signed out". While starting, login answers 503 in a few milliseconds.
- **The first login after the restart took 2.38 s**, then 0.15 to 0.41 s. ADR-0017 saw the same in the rehearsal (the first
  BCrypt login on a cold identity-service at 0.25 CPU was slow); here that is a guess, not tested. It took 52 seconds from
  the start to healthy.
- **The 401 on refresh after the restart is a defect of the probe, not evidence that users were signed out.** The probe sends
  the refresh cookie with `curl -b` but never stores the rotated cookie (`-c` is missing), so after its first successful
  refresh ("before", 200) it kept presenting the token it had just rotated. Once outside the 60-second grace window, a rotated
  token that is presented again is treated as reuse (the rule that [#93](https://github.com/yusufguc/monolith-to-microservices/pull/93)
  made hold also inside the grace window), the session is revoked and the answer is 401. So this shows the reuse rule firing.
  A browser stores the new cookie and does not do this. What the run does not show is a refresh after the restart with a
  correctly kept cookie; the step 4b rehearsal in ADR-0017 measured that case (20 of 20 sessions refreshed afterwards).
- **The pipelines were not affected:** 0 upload timeouts and 0 notification timeouts in the run. Posts left PENDING and
  dead-letter counts were not checked after this run, so "nothing was lost" is not claimed.

![Step 21 of the explainer: identity-service stopped, existing tokens keep working](img/v5-step-21.png)

### Registration to visible in core-service

`bench/results/v5/20261206-1401-e694d9b-register` (`register-probe.sh`, output `register-probe.txt`): 50 registrations, each
followed by `GET /api/users/me` through the gateway every 20 ms until it answers 200, timed from the end of the register
response. Core answers 200 once it has the user from `user-events`.

| 50 registrations | |
|---|---:|
| p50 | **166 ms** |
| p95 | **531 ms** |
| max | **996 ms** |
| visible on the first try (first answer 200) | 12 of 50 |
| smallest values | 38, 39, 43, 43, 44 ms |

Caveat: the timestamps are taken by starting `python3`, and the loop uses `curl`, so every value includes some probe overhead
(the smallest values, 38 to 59 ms, are first-try 200s and bound it). The numbers are upper bounds, not exact copy times.

![Step 20 of the explainer: registration to visible in core](img/v5-step-20.png)

### Prediction against result

| prediction | result | verdict |
|---|---|---|
| mixed p95 11 to 13 ms | 16 ms (runs 17, 16, 13); p99 81 (v4: 20) | **miss, worse than predicted** |
| upload to published unchanged | p50 835 ms (runs 836, 784, 835) against 673 (v4); p95 1,092 against 1,078 | **p50 miss** (+162 ms), p95 about unchanged |
| like to notification unchanged | p50 417 ms (v4: 415), p95 640 (v4: 639) | hit |
| stress p95 900 to 1,100 ms | 899 ms (runs 899, 749, 929); v4: 912 | **just below the range (better)** |
| memory +300 to +400 MiB, all containers | 3,586 vs 3,341 MiB (+245) | **below the range (better)** |
| registration to visible in core, p50 300 to 700 ms | 166 ms (p95 531, max 996) | **better than predicted** (upper bound, see the caveat) |
| switch outage at most 30 s, nobody signed out | measured in step 4b, not re-measured here: sign-in, registration and refresh were unavailable for 10.8 s (12.9 s from the freeze to the gateway answering from identity-service), 0 refreshes answered 401, 20 of 20 sessions refreshed at the end (rehearsal on the bench stack, 20 users, ADR-0017) | **hit** (as recorded in ADR-0017) |

Two predictions missed on the wrong side, mixed p95 and the upload p50. **The cause of either is not known.** What differs
from v4 and could matter, none of it separated by a run: there is one more JVM on the machine; the v5 runs were on battery
power, and macOS may lower the CPU speed on battery (the v4 report also records battery power for its runs, so this does
not separate the two versions, and the charge level of the v5 runs was not recorded); and the runs spread: the upload p50 over the seven expected-load runs of this
measurement (3 normal, 3 traced, 1 outage) goes 836, 784, 835, 675, 832, 836 and 671 ms, so it is noisy, and the traced and
outage runs show that the same code can give 671 to 675 as well as 836. The p95 of the upload (1,092 against 1,078) is about
unchanged. The mixed p95 of the untraced runs spans 13 to 17 ms and p99 29 to 104 ms. Nothing here is a measured cost of the
sixth service.

**The memory row.** +245 MiB for all containers is below the predicted +300 to +400, although the application containers
add up to +391 MiB (identity-service's 385 MiB is new). The difference is in the containers outside the application budget,
which came out lower than in v4 (Kafka 552.2 against 647.6, Garage 20.5 against 75.1 and Prometheus 131 against 146.4 MiB);
why was not investigated. The peak per container at expected load was 516 of 800 MiB (core-service), 384.7 of 448
(identity-service), 363.9 of 410 (notification-service), 398 of 470 (moderation-service), 352.8 of 460 (media-service) and
281.4 of 400 (api-gateway); nothing was killed or restarted.

## What got better and what got worse

Better:

- Every service owns its data now. Accounts, passwords and refresh tokens are in identity-service's database; the only
  shared code is the libraries under `libs/` (events, contracts, outbox).
- The signing key lives in one service, and every other service only verifies. Nobody was signed out by the move (rehearsal).
- The end-of-version review found a refresh-token rule that left a thief's session alive, a dead-lettering of events on a
  database blink, and a post going to moderation without an author's name, before they were measured.
- Outage behaviour is decided and measured: with identity-service down, pages and requests with an existing token kept
  answering 200 and the k6 error rate was 0.00%; sign-in and refresh answered 503 until it was back.
- Stress p95 899 ms, in the same range as v4 (912) with core-service 0.25 CPU smaller; registration is visible in
  core-service in a median of 166 ms (upper bound); the notification path is unchanged (p50 417 ms).

Worse:

- A sixth service to run and keep in step: six JVMs in 3 GiB, 84 MiB of the budget free.
- Mixed p95 16 ms against 11, p99 81 against 20, and upload to published p50 835 ms against 673, both unexplained (above).
- A new account is briefly unknown to core-service (median 166 ms, up to 996 ms in the probe); a post in that window is
  refused with 503, and a frontend shows a generic error for it.
- While identity-service is down nobody can sign in or refresh, and it takes about a minute to be healthy again with 0.25 CPU.
- core-service is at its CPU cap in the stress run again and waits for database connections (19), which it did not in v4.
- Memory: identity-service uses 385 MiB (its limit is 448 MiB) although in the benchmark it only serves the setup
  registrations and logins.

## Open issues

Carried over from the v4 report; [ADR-0017](../adr/0017-identity-service.md) ("What is not done") leaves them for a separate
hardening release after v5, so that v5's measurement shows the split alone:

- **A cold media-service is slower than the 300 ms deadline** (after an outage, images stay missing for about a minute).
- **The stress bottleneck sits at the gateway** and the CPU split of the budget is still a guess.
- **gRPC is unauthenticated** on the internal network.
- **A server error from media-service dead-letters the moderation event** (the sweeper asks again for posts left PENDING).
- **Posts are left PENDING after the sweeper's 12 attempts** if media stays down longer.
- **Jaeger is at its memory limit** (505.4 of 512 MiB in run 1 of the traced runs).

New in v5, found and not fixed:

- **`PendingPostSweeper` can resend a post saved before its author reached core-service with a null username.** Only posts
  saved before #93 can be in that state: since #93 a new post is refused with 503 until the author exists. Not fixed
  because no new post can end up like this.
- **The bench-only Prometheus and Grafana still publish on all interfaces.** Bench only; not fixed.
- **The bench setup creates posts right after registering.** With #93's 503 a slow user copy could fail the setup. This
  was not seen in any run.
- **The frontend shows a generic error for 503** ("account still being set up", identity-service down). There is no specific
  message. Not fixed (the frontend was untouched in #93).
- **A key rotation during an identity outage.** The gateway and core-service keep the key set they have (the gateway serves
  its last known set when a fetch fails; core-service uses a cached, outage-tolerant source with a 5-minute TTL), by design.
  After a rotation during an outage, a token signed with the new key is not accepted until identity-service is back: the
  gateway answers 503 for a key id it cannot check ("keys unavailable"), not 401. This was read in the code
  (`RefreshingJwkSource`, `AccessTokenVerifier`) and not run. Access tokens last 15 minutes.
- **The outage probe has a defect** (above): it does not keep the rotated refresh cookie, so its refresh result after the
  restart is not a measure of users.
- **Why mixed p95 and the upload p50 came out worse than predicted is unexplained**, as is the lower memory of the
  containers outside the application budget.

This is a portfolio project and it is not deployed; these are known limits, not planned production work.

## Limits of these numbers

- One laptop, no network between client and server; load generator and system under test share the machine.
- Power: the v5 runs were on battery power with Low Power Mode off (recorded in `meta.json`); macOS may lower the CPU speed
  on battery. The charge level was not recorded. v1 to v4 were also on battery, according to their reports.
- Stress was 3 runs here against 1 in v4, so v4's stress row is one run against a median of three; the traced runs were 3
  here against 1 in v4.
- The outage run is one run with one stop of about 60 seconds (62 s from stop to start), and its probe had the cookie defect described above. It exercised
  the outage with an existing token; the load itself did not call identity-service.
- The registration probe measures through `curl` and `python3` start-up, so its numbers are upper bounds.
- The small data set (100 posts, 50 users) and one partition per topic. The benchmark registers its users in the setup, so the
  copy of existing accounts (the switch) is covered by the step 4b rehearsal and tests, not by these numbers.
- Memory numbers of v5 are comparable with v4 (both swap off, 3 GiB budget) and not with v0 to v3.
- Runs made during the steps of v5 may have measured an older identity image (see "Harness changes"); they are not in this
  report. Only the runs of `e694d9b` are.
- The prediction was committed before any v5 measurement (`25be5b6`, in ADR-0017) and not changed.

## Reproduce

```
bench/run.sh v5                     # 3 runs, clean git tree required
bench/run.sh v5 --stress --runs 3
bench/run.sh v5 --traced --runs 3
```

The outage run is a normal-load run of the harness (version label `v5-outage`, 1 run) in which identity-service was stopped
and started again by `outage-probe.sh` for 60 seconds; `run.sh` has no outage mode, so the script is started next to it, and
it is kept with its output in `bench/results/v5/20261206-1351-e694d9b-outage/`. The registration probe is
`bench/results/v5/20261206-1401-e694d9b-register/register-probe.sh` (run against a running stack, `register-probe.sh 50 out.txt`).

Needs Docker (with the `eclipse-temurin:21-jdk` and `-jre` images available), `k6` and `python3`; see
[`bench/README.md`](https://github.com/yusufguc/monolith-to-microservices/blob/main/bench/README.md). The container names, ports and budget are in `bench/compose.bench.yml`.
