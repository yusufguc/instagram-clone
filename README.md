# Monolith to microservices, measured

One monolith split into six services, one at a time, with the same load test after every split to show what each one
cost. The app is a small Instagram-style photo feed built with Spring Boot and React. Its internal name is `instaklon`,
which you will see in database names, environment variables and metrics.

[![CI](https://github.com/yusufguc/monolith-to-microservices/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/yusufguc/monolith-to-microservices/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
![Java 21](https://img.shields.io/badge/Java-21-orange.svg)
![Spring Boot 4](https://img.shields.io/badge/Spring%20Boot-4.1-6db33f.svg)

<p align="center">
  <img src="docs/img/services.png" alt="The six services: requests through the gateway, gRPC calls to media-service, events on Kafka, a PostgreSQL database per service" width="100%">
</p>

<p align="center">
  <img src="docs/img/feed-desktop.png" alt="The feed on a desktop screen" width="62%">
  <img src="docs/img/feed-mobile.png" alt="The feed on a phone screen" width="22%">
</p>

## What this project shows


- **A strangler-fig migration, v0 to v5:** one monolith becomes six services (gateway, moderation, notification, media,
  identity, and what is left of the monolith as core-service), one extraction per version, each with an
  [ADR](docs/adr/) that says why, a report and a git tag.
- **A transactional outbox with Kafka:** events are written in the same database transaction as the change and relayed
  afterwards, so a Kafka outage costs nothing at request time (see [How events reach Kafka](#how-events-reach-kafka-outbox)).
- **An API gateway with RS256 tokens and a JWKS endpoint:** the gateway checks tokens against identity-service's public
  keys and rate-limits per user and per address with counters in Redis.
- **gRPC between services with deadlines and circuit breakers:** core-service and moderation-service call
  media-service; with it stopped, the feed still answers (without images) and posting fails closed with a 503 instead of losing
  anything ([v4 report](docs/versions/v4-media-service.md)).
- **Refresh-token rotation with reuse detection:** a spent refresh token that is presented again ends the whole session
  chain, with a short grace period for a lost reply.
- **Testcontainers integration tests:** real PostgreSQL, Kafka, Redis and Garage in the tests (704 backend and 335
  frontend tests).
- **A k6 benchmark with a prediction written before every measurement:** the same harness, seeded data and resource
  budget for every version ([`bench/`](bench/README.md)).
- **Distributed tracing:** OpenTelemetry spans from every service into Jaeger; one upload is one trace.

## Results at a glance

<p align="center">
  <img src="docs/img/architecture.png" alt="The monolith split one service per version, v0 to v5, with the p95 latency of each version at 10 times the expected load" width="100%">
</p>

Same machine, 4 CPUs for the whole application, same seeded data, median of three runs. The full scorecard, with
CPU, memory, upload and notification latency and what each step predicted, is in
[`docs/versions/README.md`](docs/versions/README.md).

| | v0 | v1 | v2 | v3 | v4 | v5 |
|---|---:|---:|---:|---:|---:|---:|
| application services | 1 | 2 | 3 | 4 | 5 | 6 |
| p95 latency at 150 it/s | 10 ms | 9 ms | 10 ms | 12 ms | 11 ms | 16 ms |
| p95 latency at 1,500 it/s | 19 ms | 717 ms | 878 ms | 1,229 ms | 912 ms | 899 ms |

At the expected load (150 iterations per second) the p95 of every version is between 9 and 16 ms. At 1,500, a stress
level, the split versions are far slower than the monolith, which has all 4 CPUs to itself. The reports explain each number.

## Quick start

You need:

- Docker with Compose v2,
- a JDK 21 (any distribution; set `JAVA_HOME` to it),
- Node 24 and npm,
- `openssl` and `python3`,
- these local ports free: 5433, 9092, 6380, 3900, 3903, 8001, 16686, 4318, 5173 and 8080 to 8096.

```
./scripts/setup.sh --with-app   # infrastructure and all six services in containers; the first run builds the images and takes several minutes
./scripts/seed-demo.sh          # demo users, follows, posts, likes and comments
cd frontend && npm ci && npm run dev
```

Then open http://localhost:5173 and sign in as `demo@example.com` / `demo12345`.

`setup.sh` creates the token signing key (`secrets/jwt-private.pem`, through `./scripts/ensure-jwt-key.sh`). A plain
`docker compose up` without that key fails: run `./scripts/ensure-jwt-key.sh` first.

This is a portfolio and learning project. It is not deployed, and the passwords and keys in the repository are
local-development values only. The user interface is in Turkish. Licensed under the [MIT License](LICENSE).

## How the series works

Each version goes through the same steps, so the history shows what it changed and what it cost:

1. an [ADR](docs/adr/) that says why,
2. small pull requests, each one building and passing CI on its own,
3. a prediction written down before measuring,
4. the same load test with the same resource budget ([`bench/`](bench/README.md)),
5. a report and an interactive step-by-step explainer ([`docs/versions/`](docs/versions/README.md)),
6. a git tag and a GitHub release with the raw results.

"The monolith" means v0 to v4. Since v5 the same code, with accounts taken out, is called core-service.

## Versions

| Version | What changed | Report | Explainer | Release |
|---|---|---|---|---|
| v0 | Monolith baseline | [report](docs/versions/v0-monolith.md) | | [v0](https://github.com/yusufguc/monolith-to-microservices/releases/tag/v0) |
| v1 | moderation-service, distributed tracing | [report](docs/versions/v1-moderation-service.md) | [explainer](https://yusufguc.github.io/monolith-to-microservices/versions/v1-moderation-service.explainer.html) | [v1](https://github.com/yusufguc/monolith-to-microservices/releases/tag/v1) |
| v2 | API gateway, RS256 + JWKS, edge validation, rate limit, admin review queue in moderation-service | [report](docs/versions/v2-api-gateway.md) | [explainer](https://yusufguc.github.io/monolith-to-microservices/versions/v2-api-gateway.explainer.html) | [v2](https://github.com/yusufguc/monolith-to-microservices/releases/tag/v2) |
| v3 | notification-service: its own database and API, `user-events` username copy, one-time import, gateway route, old read side deleted | [report](docs/versions/v3-notification-service.md) | [explainer](https://yusufguc.github.io/monolith-to-microservices/versions/v3-notification-service.explainer.html) | [v3](https://github.com/yusufguc/monolith-to-microservices/releases/tag/v3) |
| v4 | media-service: photo upload, thumbnails, signed URLs and cleanup in their own service, the first gRPC calls (deadline + circuit breaker), two-step upload with `CheckOwner`, memory budget without swap (3 GiB) | [report](docs/versions/v4-media-service.md) | [explainer](https://yusufguc.github.io/monolith-to-microservices/versions/v4-media-service.explainer.html) | [v4](https://github.com/yusufguc/monolith-to-microservices/releases/tag/v4) |
| v5 | identity-service: accounts, sign-in and the signing key leave the monolith (own database, tokens verified by everyone through its key set); the monolith's remainder is renamed core-service and learns its users from `user-events`, no foreign keys to `users`, memory budget split six ways (4 CPUs, 3 GiB) | [report](docs/versions/v5-identity-service.md) | [explainer](https://yusufguc.github.io/monolith-to-microservices/versions/v5-identity-service.explainer.html) | [v5](https://github.com/yusufguc/monolith-to-microservices/releases/tag/v5) |

The scorecard that compares the versions side by side is [`docs/versions/README.md`](docs/versions/README.md). The
explainer is a single HTML file: open it from a clone (or download it) in a browser.

## Overview

- User: sign-up/login, JWT + refresh token, profile, follow/follower relation
- Post: photo/caption sharing, feed
- Moderation: automatic NSFW/nude content check before publishing, in its own service since v1 (async, over Kafka)
- Media: Garage (S3-compatible) — original + thumbnail, pre-signed URL
- Engagement: likes, comments, trending/discover via Redis sorted set
- Notification: async notifications via Kafka (follow, like, comment, post rejected)
- Infra: PostgreSQL, Redis, Kafka, Flyway, OpenAPI, Testcontainers, OpenTelemetry + Jaeger

Load target: ~12 rps average, ~100-200 rps peak, measured with k6: see [bench/README.md](bench/README.md) for how to measure, and [docs/load-test-baseline.md](docs/load-test-baseline.md) for the first (historical) baseline.

## User Stories

**Roles:** User (public or private account), Admin/Moderator.

### Sign-up / Profile
1. As a visitor, I can sign up and log in with email + password.
2. As a user, I can set my account to **public** or **private**.

### Follow
3. As a user, I can follow a **public** account directly (no approval needed).
4. As a user, I can send a follow request to a **private** account; I can't
   see their posts until the owner approves.
5. As a private account owner, I can see incoming follow requests as a list
   and approve or reject them.

### Post / Feed
6. As a user, I can share a photo + caption; the moment I post it, it
   should look **published** in my feed (optimistic UX) — the moderation
   checker runs quickly in the background.
7. If moderation rejects my post (REJECTED), it's removed from the feed and
   I get a notification about the status.
8. As a user, I can see a chronological feed of the people I follow.
9. As a user, I can see popular posts from accounts I don't follow in a
   **Discover** tab (Redis sorted set trending).

### Moderation (Admin)
10. As an admin, I can see posts flagged as FLAGGED in a **review queue**
    list (post, user, upload time).
11. As an admin, I can **approve** a queued post to keep it published, or
    **reject** it to take it down.

### Engagement / Notifications
12. As a user, I can like a post and leave comments.
13. As a user, I get notified when someone follows me, likes my post, or
    comments on it.

## Architecture (v5)

```mermaid
flowchart LR
  U["Browser<br/>React SPA"] -->|"REST /api (CORS)"| GW["api-gateway :8080<br/>Spring Cloud Gateway"]
  GW -->|"/api/**, /swagger-ui/**, /v3/api-docs/**<br/>X-Forwarded-For"| M
  GW -->|"/api/admin/moderation/**"| S3
  GW -->|"/api/notifications/**"| N3
  GW -->|"/api/media/**"| MS
  GW -->|"/api/auth/**"| ID["identity-service :8086<br/>accounts, sign-in, key set"]
  subgraph M["core-service :8082"]
    direction TB
    M1["user profile"]
    M2["post, feed, engagement, notification events (producer only)"]
    M3["applies verdicts and admin decisions"]
    M4["outbox relay"]
  end
  subgraph S["moderation-service :8081"]
    direction TB
    S1["post-uploaded consumer"]
    S3["admin review queue API"]
    S2["outbox relay"]
  end
  subgraph NS["notification-service :8084"]
    direction TB
    N1["notifications, notification-imports, user-events consumers"]
    N3["notifications API"]
  end
  M4 -.->|"post-uploaded, notifications, user-events, notification-imports"| K{{"Kafka"}}
  K -.-> N1
  K -.-> S1
  S2 -.->|post-moderated| K
  K -.-> M3
  S3 -.->|post-reviewed| K
  NS --> PG3[("PostgreSQL<br/>notification")]
  GW -.->|"GET /.well-known/jwks.json"| ID
  NS -.->|"GET /.well-known/jwks.json"| ID
  M -.->|"GET /.well-known/jwks.json"| ID
  M --> PG[("PostgreSQL<br/>instaklon")]
  S --> PG2[("PostgreSQL<br/>moderation")]
  M --> R[("Redis")]
  GW --> R
  MS["media-service :8085, gRPC :9085"] --> G[("Garage S3")]
  MS --> PG4[("PostgreSQL<br/>media")]
  M2 ==>|"gRPC: GetSignedUrls, CheckOwner"| MS
  S1 ==>|"gRPC: Download"| MS
  S1 -->|HTTP| N["NudeNet model"]
```

The gateway is the only address the browser knows: it answers CORS, checks the access token against identity-service's public
keys, limits requests per user (or per address) with counters in Redis, and forwards the request to core-service, telling
it who the caller was through `X-Forwarded-For` (core-service believes that header only from trusted proxies) and
continuing the trace ([ADR-0009](docs/adr/0009-api-gateway.md), [ADR-0011](docs/adr/0011-edge-authentication-and-rate-limit.md)).
When a service behind it is down or too slow the gateway answers `503` (`502` when the answer is unusable) with a JSON
`{"error": ...}` body and CORS headers, never a bare `500`.
Each service
writes only its own database; the only path between them is Kafka, through a transactional outbox on each
side. Post status flow: `PENDING → PUBLISHED | FLAGGED | REJECTED`. `FLAGGED` posts wait in an admin review queue (user
stories 10-11); an admin decision moves them to `PUBLISHED` or `REJECTED`. The step-by-step version of this, with the
failure cases, is the [v1 explainer](https://yusufguc.github.io/monolith-to-microservices/versions/v1-moderation-service.explainer.html) (moderation) and the
[v2 explainer](https://yusufguc.github.io/monolith-to-microservices/versions/v2-api-gateway.explainer.html) (the gateway and the admin path). v2 is measured
([report](docs/versions/v2-api-gateway.md)) and released as [v2](https://github.com/yusufguc/monolith-to-microservices/releases/tag/v2). The [v3 explainer](https://yusufguc.github.io/monolith-to-microservices/versions/v3-notification-service.explainer.html) follows a notification through its move into notification-service; v3 is measured ([report](docs/versions/v3-notification-service.md)) and released as [v3](https://github.com/yusufguc/monolith-to-microservices/releases/tag/v3). The [v4 explainer](https://yusufguc.github.io/monolith-to-microservices/versions/v4-media-service.explainer.html) follows a photo through its move into media-service and the first gRPC calls between services; v4 is measured ([report](docs/versions/v4-media-service.md)) and released as [v4](https://github.com/yusufguc/monolith-to-microservices/releases/tag/v4). The [v5 explainer](https://yusufguc.github.io/monolith-to-microservices/versions/v5-identity-service.explainer.html) follows an account through its move into identity-service and the rename of the monolith to core-service; v5 is measured ([report](docs/versions/v5-identity-service.md)) and released as [v5](https://github.com/yusufguc/monolith-to-microservices/releases/tag/v5).

## ADRs

- [ADR-0001: Monolith with feature-based package structure](docs/adr/0001-monolith-with-feature-packages.md)
- [ADR-0002: PostgreSQL as primary database](docs/adr/0002-postgresql-as-primary-database.md)
- [ADR-0003: Async moderation pipeline via Kafka](docs/adr/0003-async-moderation-via-kafka.md)
- [ADR-0004: Self-hosted open-source NSFW model](docs/adr/0004-self-hosted-nsfw-model.md)
- [ADR-0005: Garage instead of MinIO for object storage](docs/adr/0005-garage-instead-of-minio.md)
- [ADR-0006: Shared libraries hold contracts, with one infrastructure exception](docs/adr/0006-shared-libraries-hold-contracts.md)
- [ADR-0007: Extract automatic moderation into moderation-service](docs/adr/0007-extract-moderation-service.md)
- [ADR-0008: Distributed tracing with OpenTelemetry and Jaeger](docs/adr/0008-distributed-tracing.md)
- [ADR-0009: API gateway in front of the monolith](docs/adr/0009-api-gateway.md)
- [ADR-0010: RS256 access tokens and a JWKS endpoint](docs/adr/0010-rs256-access-tokens-and-jwks.md)
- [ADR-0011: Token validation and request limits at the gateway](docs/adr/0011-edge-authentication-and-rate-limit.md)
- [ADR-0012: The admin review queue moves to moderation-service](docs/adr/0012-admin-review-in-moderation-service.md)
- [ADR-0013: Notifications move into notification-service](docs/adr/0013-notification-service.md)
- [ADR-0014: Media moves into media-service, behind the first synchronous service call](docs/adr/0014-media-service.md)
- [ADR-0015: Memory budget without swap](docs/adr/0015-memory-budget-without-swap.md)
- [ADR-0016: Application memory budget of 3 GiB from v4](docs/adr/0016-memory-budget-3-gib.md)
- [ADR-0017: Accounts move into identity-service, the monolith's remainder becomes core-service](docs/adr/0017-identity-service.md)

## Tech Stack

- Backend: Spring Boot, PostgreSQL, Redis, Kafka, Garage (S3-compatible), Flyway, OpenAPI
- Test: Testcontainers, k6 (load testing)
- Frontend: React, TypeScript, Vite, Tailwind
- Operations: Docker Compose, GitHub Actions CI, Prometheus + Grafana, OpenTelemetry + Jaeger

## Roadmap

The versions in the table above each took one part out of the monolith into its own service, and each is measured against
the ones before it: an API gateway (v2), notification (v3), media (v4) and identity (v5, which also leaves the remainder
of the monolith as core-service). All four are measured. v5 is the last version of the series; what is left undone is
listed under "Open issues" in the [v5 report](docs/versions/v5-identity-service.md#open-issues).

## Local Development

### Infrastructure

```
./scripts/setup.sh            # Postgres (5433) + Kafka (9092) + Redis (6380) + Garage (3900) + NSFW model (8001) + Jaeger (16686), bucket/key bootstrapped; all published on 127.0.0.1 only
./scripts/healthcheck.sh      # check whether Postgres is accepting connections
./scripts/backup.sh           # pg_dump a timestamped snapshot into backups/ (gitignored)
./scripts/seed.sh             # seed fake data into a separate instaklon_seed DB (not the app's schema)
./scripts/seed-demo.sh        # demo users, follows, posts (real uploads), likes and comments through the API (needs the API, Kafka, Garage and the model service running); see "Demo photos" below
python3 scripts/nsfw-scores.py <folder>  # model score per image (numbers only) and how many pass each threshold; for choosing the moderation thresholds
./scripts/setup.sh --with-app  # same, plus gateway, core-service, moderation-service, notification-service, media-service and identity-service in containers (http://localhost:8080 is the gateway)
```

`seed.sh` wraps the Go CLI in `tools/seeder`, which talks to its own
`instaklon_seed` database — kept isolated so its throwaway tables never
collide with the application's Flyway-managed schema in the main
`instaklon` database.

#### Demo photos

`scripts/demo-photos/` holds eleven generated photos (no real people), one per demo post. They are used in sorted
file-name order, in the order of the `POSTS` list in `scripts/seed_demo.py`; to use your own, replace them with image files
(`.jpg`, `.jpeg`, `.png` or `.gif`, at most 10 MB each). A post without a file gets a generated striped pattern, and
`./scripts/seed-demo.sh --patterns` draws patterns for every post. A real photo goes through the same NSFW check
as any upload; if a post ends up `FLAGGED` (which never shows in a feed) the script prints a warning that names the file.
Re-running is safe: when the demo users exist nothing is added unless `--force` is given.

### Environment variables

`.env.example` lists every environment variable the services read, with the value they use on a developer machine. It is a
reference and a template, not a file the build loads for you: the services read plain environment variables and have the same
defaults built in, and `docker-compose.yml` sets its own values for the containers. To change something, copy the lines you need
into your shell (`set -a; source .env.example; set +a`) or into a `.env` file of your own (gitignored) and export it before
starting a service with `mvnw`. The Garage key and the passwords in it are local-development values.

### Backend

You need a JDK 21 of any distribution; point `JAVA_HOME` at it. On macOS with Homebrew, for example:
`export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home`.



```
./mvnw -pl services/identity-service -am spring-boot:run     # start identity-service on :8086 (accounts, sign-in, the key set; first, the others fetch its keys)
INSTAKLON_JWKS_URI=http://localhost:8086/.well-known/jwks.json \
./mvnw -pl services/core-service -am spring-boot:run         # start the API on :8082 (behind the gateway; needs identity-service's key set)
./mvnw -pl services/moderation-service -am spring-boot:run   # start moderation-service on :8081
./mvnw -pl services/notification-service -am spring-boot:run # start notification-service on :8084
./mvnw -pl services/media-service -am spring-boot:run        # start media-service on :8085 (photo upload; gRPC on :9085)
./mvnw -pl services/api-gateway spring-boot:run              # start the gateway on :8080 (the address the frontend uses)
./mvnw test              # unit + Testcontainers integration tests (stub NSFW checker, no model service needed)
```

**Many processes, one address.** The browser (and every `curl` below) talks to the gateway on `:8080`; it forwards to the
services behind it (core-service on `:8082`, `GATEWAY_CORE_URI` changes that target; identity-service, notification-service, media-service and moderation-service have their own routes). Each service verifies the access token itself with identity-service's key set, which is why `INSTAKLON_JWKS_URI` (`.env.example`) must be set when core-service is started with `spring-boot:run`. Browser CORS is configured only in the gateway
(`INSTAKLON_CORS_ALLOWED_ORIGINS`). core-service takes the caller's address from `X-Forwarded-For` only when the request
comes from loopback or a private range (`INSTAKLON_TRUSTED_PROXIES`, [ADR-0009](docs/adr/0009-api-gateway.md)); in local
development everything is on loopback, so that is not a security boundary there. Without the gateway the
frontend cannot call the API: core-service sends no CORS headers.

**core-service no longer moderates on its own.** An uploaded post stays `PENDING` until moderation-service is running:
it reads `post-uploaded` from Kafka, scores the photo with the NSFW model and answers with `post-moderated`, which the
core-service applies (see [ADR-0007](docs/adr/0007-extract-moderation-service.md)). Start both services for the upload ->
`PUBLISHED` flow; if moderation-service is down, posts simply wait (and are asked about again by the sweeper) and get
their verdict once it is back. moderation-service has its own database `moderation` on the same Postgres server
(`scripts/setup.sh` creates it); it has no Garage key, the photos come from media-service. Its health is at
`http://localhost:8091/actuator/health` (the management port; :8081 serves the admin review API, see below). Messages neither service could process end up in `<topic>.DLT`.

**Access tokens** are RS256 JWTs (15 minutes; claims `sub` = user id, `email`, `role`, `iss` = `instaklon`), issued by
identity-service ([ADR-0017](docs/adr/0017-identity-service.md)), and core-service authenticates a request from the token alone
([ADR-0010](docs/adr/0010-rs256-access-tokens-and-jwks.md)). The public keys are at `http://localhost:8086/.well-known/jwks.json`
(identity-service, not routed through the gateway). core-service has no key and no sign-in since step 5: it fetches that key set from
`INSTAKLON_JWKS_URI`, which is required (blank makes it fail at startup; compose and `.env.example` set it). The compose stack has a
stable signing key: `scripts/setup.sh` (and `bench/run.sh`) generate `secrets/jwt-private.pem` once (gitignored, never replaced) and
compose mounts it read-only into identity-service; `docker compose up` without the file fails with a clear error,
`scripts/ensure-jwt-key.sh` makes it. Without a configured key identity-service generates one in memory at startup and logs a WARN, so
tokens stop working when it restarts; the frontend then refreshes automatically.

**Accounts are identity-service's.** Registration, sign-in, refresh and sign-out are served by it (`/api/auth/**`, routed by the
gateway); core-service keeps only the social profile of a user (id, username, privacy, created at), which it learns from the
`user-events` topic. The one-time copy of accounts (step 4) is done and its tooling is gone (step 5, the point of no return of
ADR-0017): a database that still has core-service's old `users` columns loses them with migration V26.

For identity-service started with `mvnw`, a stable key:

```bash
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out jwt-private.pem   # never commit it
export IDENTITY_JWT_PRIVATE_KEY_FILE=$PWD/jwt-private.pem   # or IDENTITY_JWT_PRIVATE_KEY with the PEM content
# IDENTITY_JWT_KEY_ID names it (default: a thumbprint of the public key)
```

To rotate, generate a new key and start identity-service with it as `IDENTITY_JWT_PRIVATE_KEY(_FILE)` while the old key's *public* half is
listed in `IDENTITY_JWT_PREVIOUS_PUBLIC_KEYS` (or `..._FILE`; one or more PEM blocks): `openssl pkey -in old.pem -pubout`.
Old tokens keep validating and the JWKS publishes both keys. After 15 minutes, remove the previous public key. `jwt.secret`
is no longer an access-token key; it only derives the proof of the refresh cookie. A role change, or a user who is deleted
or demoted, applies at the next token (at most 15 minutes); a refresh reads the database.

**The gateway checks the token first** ([ADR-0011](docs/adr/0011-edge-authentication-and-rate-limit.md)). It fetches
identity-service's keys from `GATEWAY_JWKS_URI` (default `http://localhost:8086/.well-known/jwks.json`) and answers `401` itself,
without forwarding, to a missing, expired, tampered, non-RS256 or wrong-issuer token on anything under `/api` except
`/api/auth/**` (the Swagger paths are open too, as in core-service). core-service validates the same token again. After an
identity-service restart with a generated key, the first token with the new key id makes the gateway fetch the keys again, at most
every `GATEWAY_JWKS_MIN_REFETCH_INTERVAL` (5 s); no gateway restart is needed. If the keys cannot be fetched at all the
answer is `503`, not `401`, so the frontend does not end a session over it.

Once running: API docs at `http://localhost:8080/swagger-ui.html`
(core-service's OpenAPI JSON at `/v3/api-docs`, notification-service's at `/v3/api-docs/notifications`,
moderation-service's at `/v3/api-docs/moderation`, media-service's at `/v3/api-docs/media`, identity-service's at `/v3/api-docs/identity`; the frontend's `npm run gen:api` fetches all five and joins them, see [frontend/README.md](frontend/README.md)). All endpoints except `/api/auth/**` and
the docs require a JWT (`Authorization: Bearer <accessToken>`). Example
flow:

```
curl -c cookies.txt -X POST localhost:8080/api/auth/register -H 'Content-Type: application/json' \
  -d '{"username":"alice","email":"alice@example.com","password":"changeme123"}'
# -> { "accessToken": "...", "userId": 1, "username": "alice" }, plus a refresh_token httpOnly cookie (saved by -c)

curl -X POST localhost:8080/api/media -H 'Authorization: Bearer <accessToken>' \
  -F 'image=@photo.jpg;type=image/jpeg'   # step 1, the upload: -> { "mediaKey": "...", "thumbnailKey": "..." }
curl -X POST localhost:8080/api/posts -H 'Authorization: Bearer <accessToken>' -H 'Content-Type: application/json' \
  -d '{"mediaKey":"<mediaKey>","caption":"first post"}'   # step 2, returns status: PENDING, imageUrl, thumbnailUrl
# Right after registering, this can answer 503 with Retry-After: 2 while the new account is still reaching core-service; try again.
curl localhost:8080/api/posts/1 -H 'Authorization: Bearer <accessToken>' # a moment later: status: PUBLISHED

curl -b cookies.txt -c cookies.txt -X POST localhost:8080/api/auth/refresh   # rotates the cookie, returns a new access token
# If that reply never reaches the client, retrying with the OLD cookie within `jwt.refresh-grace-ms` (60 s) is answered
# with the same new cookie that was already issued (and a fresh access token) instead of signing the user out.
# Not after a logout, or once the new cookie has itself been used and rotated; presenting such a spent cookie ends the whole session.
# The cookie is `<row id>.<proof>`, the proof an HMAC under a key derived from `jwt.secret`; the database stores only a
# random nonce, so a copy of the table is not a set of working sessions. Changing `jwt.secret` ends every session.
# Old and rotated rows are deleted by a background job once they can no longer matter.
curl -b cookies.txt -X POST localhost:8080/api/auth/logout                    # revokes it and clears the cookie

curl -X PATCH localhost:8080/api/users/me/privacy -H 'Content-Type: application/json' \
  -H 'Authorization: Bearer <accessToken>' -d '{"privateAccount": true}'
curl -X POST localhost:8080/api/users/2/follow -H 'Authorization: Bearer <accessToken>'
# -> status: ACCEPTED if user 2 is public, PENDING if private

curl localhost:8080/api/follow-requests -H 'Authorization: Bearer <accessToken>'         # as the account owner
curl -X POST localhost:8080/api/follow-requests/1/approve -H 'Authorization: Bearer <accessToken>'

curl localhost:8080/api/users/me -H 'Authorization: Bearer <accessToken>'          # includes your own email
curl localhost:8080/api/users/2 -H 'Authorization: Bearer <accessToken>'           # someone else's public profile, no email
curl localhost:8080/api/users/search?q=ali -H 'Authorization: Bearer <accessToken>'
curl localhost:8080/api/users/2/followers -H 'Authorization: Bearer <accessToken>'  # 403 if user 2 is private and you're not them
curl localhost:8080/api/users/2/following -H 'Authorization: Bearer <accessToken>'

curl -X POST localhost:8080/api/posts/1/like -H 'Authorization: Bearer <accessToken>'      # {"liked":true,"likeCount":1}
curl -X DELETE localhost:8080/api/posts/1/like -H 'Authorization: Bearer <accessToken>'     # unlike
curl -X POST localhost:8080/api/posts/1/comments -H 'Content-Type: application/json' \
  -H 'Authorization: Bearer <accessToken>' -d '{"body":"nice!"}'
curl localhost:8080/api/posts/1/comments -H 'Authorization: Bearer <accessToken>'

curl localhost:8080/api/feed -H 'Authorization: Bearer <accessToken>'       # chronological, people you follow
curl localhost:8080/api/discover -H 'Authorization: Bearer <accessToken>'   # trending, via Redis sorted set

curl localhost:8080/api/notifications -H 'Authorization: Bearer <accessToken>'   # answered by notification-service; FOLLOW/LIKE/COMMENT/POST_REJECTED
curl -X POST localhost:8080/api/notifications/1/read -H 'Authorization: Bearer <accessToken>'
```

### Health and metrics

- Actuator is on core-service's **management port**, `:8083` (`INSTAKLON_MANAGEMENT_PORT`), not on `:8082` and not through the
  gateway: the public port serves none of it. The management port needs no token, so keep it off the network (compose
  publishes it on `127.0.0.1` only; [ADR-0010](docs/adr/0010-rs256-access-tokens-and-jwks.md)).
- `GET http://localhost:8083/actuator/health/liveness` and `/actuator/health/readiness` are for a load balancer or an orchestrator.
  Readiness needs the database, not Redis: the API keeps working without Redis, so a Redis outage must not take an
  instance out of rotation. `/actuator/health` also shows Redis, so operators see the problem.
- `GET http://localhost:8083/actuator/prometheus` (and `/actuator/metrics`) need no token on that port.
  Besides the usual JVM and HTTP numbers it exposes the signs of trouble specific to this system:
  `instaklon_outbox_unsent_events` and `instaklon_outbox_oldest_unsent_age_seconds` (events not reaching Kafka),
  `instaklon_posts_pending_moderation` and `instaklon_posts_oldest_pending_age_seconds` (posts waiting for the model),
  `instaklon_moderation_verdicts_total{verdict}`, `instaklon_moderation_requeued_total` and
  `instaklon_redis_failures_total`. A count or an age that keeps growing means something downstream is not keeping up.

### Rate limiting

Sign-in and registration are limited, with counters in Redis (when Redis is down they let everything through, since
refusing everybody would be a worse outage than the abuse). Answered with `429` and a `Retry-After` header (seconds).

- **Failed sign-ins per address and email:** 5 within 15 minutes lock that account for the rest of the window, even for
  the right password. A sign-in that works starts that count again.
- **Failed sign-ins per address:** 30 within 15 minutes lock sign-ins from that address, so trying one password at
  each of many accounts does not get around the first rule. A successful sign-in does not clear this one.
- **Registrations per address:** 10 per hour.

Settings (`app.ratelimit.*`): `login-failures`, `login-failure-window`, `login-failures-per-ip`, `register-per-ip`,
`register-window`. The address is the one the connection comes from; behind a reverse proxy that is the proxy's, so
set `server.forward-headers-strategy` for the real client address to be used.

The gateway has a general limit of its own in front of these, with counters in Redis (database `INSTAKLON_REDIS_HOST` /
`INSTAKLON_REDIS_PORT`, default `localhost:6380`): a token bucket per signed-in user (the token's user id), and per client
address for everyone else, where the address is the one the gateway's connection came from (a client-sent
`X-Forwarded-For` is ignored unless the sender is in `GATEWAY_TRUSTED_PROXIES`). Over the limit: `429` with `Retry-After`
and `{"error": ...}`. Redis down: requests pass. Defaults are generous (a runaway client, not a traffic shape); set
`GATEWAY_RATE_LIMIT_USER_REPLENISH_RATE` / `_USER_BURST_CAPACITY` (default 100 per second, burst 200) and
`GATEWAY_RATE_LIMIT_IP_REPLENISH_RATE` / `_IP_BURST_CAPACITY` (default 50 per second, burst 100).

### Frontend

```
cd frontend && npm ci && npm run dev   # http://localhost:5173
```

After `./scripts/seed-demo.sh`, log in as `demo@example.com` / `demo12345` (the other demo users share the password).
See [frontend/README.md](frontend/README.md). The API must be running (`./mvnw -pl services/core-service -am spring-boot:run`
or `./scripts/setup.sh --with-app`); browser origins it accepts are set with
`INSTAKLON_CORS_ALLOWED_ORIGINS` (default `http://localhost:5173`).

### How events reach Kafka (outbox)

The API never waits on Kafka. An event (a post was uploaded, a notification) is written to the `outbox_events` table in
the same database transaction as the change that causes it, and a relay sends the waiting rows to Kafka (every 500 ms,
oldest first; `app.outbox.*`). A Kafka outage therefore costs nothing at request time, and what was waiting goes out when
Kafka is back. Delivery is at least once, so consumers must tolerate seeing an event twice (core-service applies a
verdict only to a post that is still PENDING; moderation-service answers a repeated question from its stored result). An event that can never be sent (unknown type, unreadable payload) is set
aside in the table (`failed_at`, `failure`) instead of blocking the ones behind it; sent rows are deleted after a day.
Several instances of the API can run: they take different rows (`FOR UPDATE SKIP LOCKED`). The relay runs on its own
daemon thread and stops with the application; stopping waits a few seconds for a round under way and then lets go of
it (a blocked read on a vanished database cannot be interrupted), so an unreachable database never holds shutdown up.

Topics that carry the current state of something rather than a one-off fact are compacted: `user-events` (key = user id,
one message per user created plus a one-time seed of the existing users, `cleanup.policy=compact`) keeps only the latest
message per user, so a consumer such as notification-service can always rebuild its copy by reading it from the start.

### Tracing (Jaeger)

Every service exports traces to Jaeger, which `./scripts/setup.sh` starts. One upload is one trace: the HTTP request,
the outbox send, moderation-service's processing, its reply and core-service applying it (see
[ADR-0008](docs/adr/0008-distributed-tracing.md)).

1. Start the infrastructure and the services, upload a photo (or `./scripts/seed-demo.sh`).
2. Open http://localhost:16686, pick service `core-service`, operation `http post /api/posts`, **Find Traces**. The trace
   with spans from both `core-service` and `moderation-service` is that upload; its spans are `post-uploaded send`,
   `post-uploaded process`, `post-moderated send` and `post-moderated process`.
3. Scripted: `curl -s -G localhost:16686/api/v3/traces --data-urlencode query.service_name=moderation-service
   --data-urlencode query.start_time_min=<RFC 3339> --data-urlencode query.start_time_max=<RFC 3339>`.

Settings: `INSTAKLON_TRACING_SAMPLING` (default `1.0`; `0` turns tracing off in effect) and
`INSTAKLON_OTLP_TRACES_ENDPOINT` (default `http://localhost:4318/v1/traces`). Jaeger keeps traces in memory only. The
benchmark ([`bench/`](bench/README.md)) runs with sampling 0.

### Admin and the review queue

Posts the NSFW check cannot decide on (score between the FLAGGED and REJECTED thresholds) wait in a review queue.
Admins see it in the UI under `/yonetim` (labelled "Yönetim", Turkish for "Admin") or through `GET /api/admin/moderation/flagged`; they publish
(`POST .../posts/{id}/approve`, silent) or reject (`.../reject`, the author is notified) each post once. Every decision
is recorded by moderation-service (table `review_decisions`; core-service's `moderation_decisions` is history and no longer
written). Everything under `/api/admin/**` answers 403 to non-admins.

The queue lives in **moderation-service** ([ADR-0012](docs/adr/0012-admin-review-in-moderation-service.md)): the gateway
routes `/api/admin/moderation/**` there (`GATEWAY_MODERATION_URI`), and the service checks the access tokens
itself (`MODERATION_JWKS_URI`, role claim `ADMIN`). A decision is recorded there and sent as `post-reviewed`; core-service
alone changes `posts.status` and notifies the author, so a decision shows up on the post about a second later.

Rejections can be undone. The rejected list (`/yonetim/reddedilenler`, "Reddedilenler" in the UI; `GET /api/admin/moderation/rejected`) shows the
rejected posts, newest first, whether the model (score at or above the REJECTED threshold, which never reach the queue)
or an admin rejected them. `POST .../posts/{id}/restore` publishes one directly and sends its author
a notification that the post was reviewed again and published. Like every decision it is a conditional update (only a still-REJECTED
post can be restored, once) and is recorded as RESTORED.

There is deliberately no API to make someone an admin. Use the script. The role is a claim of the access token, so the
change applies to the next token (the frontend gets one within 15 minutes, or at once after signing in again):

```bash
./scripts/set-role.sh you@example.com ADMIN   # or USER to take it back
```

### Ports

| Service              | Port | How it runs |
|-----------------------|------|---------|
| PostgreSQL            | 5433 | container, started by `./scripts/setup.sh` |
| Kafka                 | 9092 | container, started by `./scripts/setup.sh` |
| Garage (S3 API)       | 3900 | container, started by `./scripts/setup.sh` |
| Garage (admin API)    | 3903 | container, started by `./scripts/setup.sh` |
| Redis                 | 6380 | container, started by `./scripts/setup.sh` |
| NSFW model (FastAPI)  | 8001 | container, started by `./scripts/setup.sh` (called by moderation-service) |
| Jaeger UI             | 16686 | container, started by `./scripts/setup.sh` |
| Jaeger OTLP/HTTP      | 4318 | container, started by `./scripts/setup.sh` (spans from every service) |
| Frontend (Vite dev)   | 5173 | `npm run dev` in `frontend/` |
| api-gateway           | 8080 | `./mvnw -pl services/api-gateway spring-boot:run`, or a container via `setup.sh --with-app` (not both: same port). The browser's address; its actuator is on 8090 (loopback only in compose) |
| Spring Boot API (core-service) | 8082 | `./mvnw -pl services/core-service -am spring-boot:run`, or a container via `setup.sh --with-app` (published on 127.0.0.1 only). Reach it through the gateway (needs `INSTAKLON_JWKS_URI`, identity-service's key set) |
| core-service actuator     | 8083 | Management port of core-service: health, metrics, prometheus, no token (published on 127.0.0.1 only) |
| moderation-service    | 8081 | `./mvnw -pl services/moderation-service -am spring-boot:run`, or a container via `setup.sh --with-app` (admin review API on :8081; actuator on :8091) |
| notification-service  | 8084 | `./mvnw -pl services/notification-service -am spring-boot:run`, or a container via `setup.sh --with-app`. Owns the notifications (ADR-0013): its own database `notification`, a copy of every notification (live from `notifications`, the existing ones once from `notification-imports`) and of every `(user id, username)` from the compacted `user-events` topic; serves `/api/notifications/**` (the gateway routes there, `GATEWAY_NOTIFICATION_URI`) and checks the access tokens itself (`NOTIFICATION_JWKS_URI`); actuator on :8094 |
| identity-service      | 8086 | `./mvnw -pl services/identity-service -am spring-boot:run`, or a container via `setup.sh --with-app` (ADR-0017; serves `/api/auth/**` and the key set `/.well-known/jwks.json`). Own database `identity` and database user `identity` (`users`, `refresh_tokens`); actuator on :8096 |
| media-service         | 8085 | `./mvnw -pl services/media-service -am spring-boot:run`, or a container via `setup.sh --with-app` (ADR-0014). Takes the browser's photo upload at `POST /api/media` (multipart `image`, access token required, identity-service's RS256 key set via `MEDIA_JWKS_URI`) and reads and writes Garage with a key of its own, the only Garage key (read and write, not owner; `scripts/setup-garage.sh`); removes photos that were uploaded and never posted, after 24 hours (`instaklon.media.cleanup.*`, ADR-0014 step 6); own database `media` (`media_objects`: who uploaded each photo, and which post uses it); answers gRPC on :9085 (`libs/contracts/src/main/proto/media.proto`: `Download`, `GetSignedUrls`, `CheckOwner`; internal only, published on 127.0.0.1) with server reflection; actuator on :8095 |
