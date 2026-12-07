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

## What this project shows

- **A strangler-fig migration, v0 to v5:** one monolith becomes six services (gateway, moderation, notification, media,
  identity, and what is left of the monolith as core-service), one extraction per version, each with an
  [ADR](docs/adr/) that says why, a report and a git tag.
- **A transactional outbox with Kafka:** events are written in the same database transaction as the change and relayed
  afterwards, so a Kafka outage costs nothing at request time
  ([how it works](docs/development.md#how-events-reach-kafka-outbox)).
- **An API gateway with RS256 tokens and a JWKS endpoint:** the gateway checks tokens against identity-service's public
  keys and rate-limits per user and per address with counters in Redis.
- **gRPC between services with deadlines and circuit breakers:** with media-service stopped, the feed still answers
  (without images) and posting fails closed with a 503 instead of losing anything
  ([v4 report](docs/versions/v4-media-service.md)).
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

Same machine, 4 CPUs for the whole application, same seeded data, median of three runs.

| | v0 | v1 | v2 | v3 | v4 | v5 |
|---|---:|---:|---:|---:|---:|---:|
| application services | 1 | 2 | 3 | 4 | 5 | 6 |
| p95 latency at 150 it/s | 10 ms | 9 ms | 10 ms | 12 ms | 11 ms | 16 ms |
| p95 latency at 1,500 it/s | 19 ms | 717 ms | 878 ms | 1,229 ms | 912 ms | 899 ms |

At the expected load (150 iterations per second) the p95 of every version is between 9 and 16 ms. At 1,500, a stress
level, the split versions are far slower than the monolith, which has all 4 CPUs to itself. The full scorecard, with
CPU, memory, upload and notification latency and what each step predicted, is in
[`docs/versions/README.md`](docs/versions/README.md).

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

Then open http://localhost:5173 and sign in as `demo@example.com` / `demo12345`. The user interface is in Turkish.

`setup.sh` also creates the token signing key (`secrets/jwt-private.pem`). A plain `docker compose up` without that key
fails: run `./scripts/ensure-jwt-key.sh` first.

Running each service on its own, every setting, the API with `curl` examples, metrics, tracing and the admin tools are
in the [development guide](docs/development.md).

This is a portfolio and learning project. It is not deployed, and the passwords and keys in the repository are
local-development values only.

## Versions

Each version goes through the same steps:

1. an [ADR](docs/adr/) that says why,
2. small pull requests, each one building and passing CI on its own,
3. a prediction written down before measuring,
4. the same load test with the same resource budget ([`bench/`](bench/README.md)),
5. a report and an interactive step-by-step explainer that opens in the browser,
6. a git tag and a GitHub release with the raw results.

| Version | What changed | Report | Explainer | Release |
|---|---|---|---|---|
| v0 | Monolith baseline | [report](docs/versions/v0-monolith.md) | | [v0](https://github.com/yusufguc/monolith-to-microservices/releases/tag/v0) |
| v1 | moderation-service, distributed tracing | [report](docs/versions/v1-moderation-service.md) | [explainer](https://yusufguc.github.io/monolith-to-microservices/versions/v1-moderation-service.explainer.html) | [v1](https://github.com/yusufguc/monolith-to-microservices/releases/tag/v1) |
| v2 | API gateway, RS256 + JWKS, token check and rate limit at the gateway, admin review queue in moderation-service | [report](docs/versions/v2-api-gateway.md) | [explainer](https://yusufguc.github.io/monolith-to-microservices/versions/v2-api-gateway.explainer.html) | [v2](https://github.com/yusufguc/monolith-to-microservices/releases/tag/v2) |
| v3 | notification-service with its own database and API | [report](docs/versions/v3-notification-service.md) | [explainer](https://yusufguc.github.io/monolith-to-microservices/versions/v3-notification-service.explainer.html) | [v3](https://github.com/yusufguc/monolith-to-microservices/releases/tag/v3) |
| v4 | media-service: photo upload, thumbnails and signed URLs, the first gRPC calls (deadline + circuit breaker), memory budget without swap (3 GiB) | [report](docs/versions/v4-media-service.md) | [explainer](https://yusufguc.github.io/monolith-to-microservices/versions/v4-media-service.explainer.html) | [v4](https://github.com/yusufguc/monolith-to-microservices/releases/tag/v4) |
| v5 | identity-service: accounts, sign-in and the signing key leave the monolith; the rest of it is renamed core-service | [report](docs/versions/v5-identity-service.md) | [explainer](https://yusufguc.github.io/monolith-to-microservices/versions/v5-identity-service.explainer.html) | [v5](https://github.com/yusufguc/monolith-to-microservices/releases/tag/v5) |

"The monolith" means v0 to v4; since v5 the same code, with accounts taken out, is called core-service. v5 is the last
version of the series. What is left undone is listed under "Open issues" in the
[v5 report](docs/versions/v5-identity-service.md#open-issues).

## What the app does

- Sign up and sign in with email and password; an account is public or private.
- Follow a public account directly, or send a request to a private one, which its owner approves or rejects.
- Share a photo with a caption. It is published after an automatic NSFW check (a self-hosted NudeNet model).
- A chronological feed of the people you follow, and a Discover tab with popular posts (a Redis sorted set).
- Likes, comments, and notifications for follows, likes, comments and rejected posts.
- Posts the model cannot decide on wait in an admin review queue; an admin publishes or rejects them.

## Architecture (v5)

```mermaid
flowchart LR
  U["Browser<br/>React SPA"] -->|"REST /api"| GW["api-gateway :8080"]
  GW -->|"/api/auth/**"| ID["identity-service :8086<br/>accounts, sign-in, key set"]
  GW -->|"/api/**"| CORE["core-service :8082<br/>profiles, posts, feed, likes, comments"]
  GW -->|"/api/media/**"| MS["media-service :8085<br/>photos, gRPC :9085"]
  GW -->|"/api/notifications/**"| NS["notification-service :8084"]
  GW -->|"/api/admin/moderation/**"| MOD["moderation-service :8081<br/>NSFW check, review queue"]
  CORE ==>|"gRPC: GetSignedUrls, CheckOwner"| MS
  MOD ==>|"gRPC: Download"| MS
  MOD -->|HTTP| NSFW["NudeNet model"]
  ID -.->|user-events| K{{"Kafka"}}
  CORE -.->|"post-uploaded, notifications"| K
  MOD -.->|"post-moderated, post-reviewed"| K
  K -.->|"user-events, post-moderated, post-reviewed"| CORE
  K -.->|post-uploaded| MOD
  K -.->|"notifications, user-events"| NS
  ID --> DB1[("PostgreSQL<br/>identity")]
  CORE --> DB2[("PostgreSQL<br/>instaklon")]
  MOD --> DB3[("PostgreSQL<br/>moderation")]
  NS --> DB4[("PostgreSQL<br/>notification")]
  MS --> DB5[("PostgreSQL<br/>media")]
  MS --> G[("Garage S3")]
  GW --> R[("Redis")]
  CORE --> R
```

The browser knows only the gateway. The gateway checks the access token, limits requests per user with counters in
Redis and sends each path to the service that owns it; every service checks the token again with identity-service's
public keys. Each service writes only its own database. Services talk in two ways: events on Kafka, each written through
a transactional outbox in the same transaction as the change, and, since v4, direct gRPC calls to media-service with a
deadline and a circuit breaker. When a service is down or too slow the gateway answers `503` with a JSON body, never a
bare `500`.

A new post is `PENDING`. moderation-service reads `post-uploaded`, downloads the photo from media-service, scores it and
answers with `post-moderated`; core-service then marks the post `PUBLISHED`, `FLAGGED` or `REJECTED`. `FLAGGED` posts wait
in the admin review queue. The explainers in the table above follow each of these paths step by step, failures included.

## Design decisions (ADRs)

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

## Tech stack

- Backend: Java 21, Spring Boot, Spring Cloud Gateway, PostgreSQL, Redis, Kafka, gRPC, Garage (S3-compatible), Flyway, OpenAPI
- Frontend: React, TypeScript, Vite, Tailwind
- Tests: JUnit, Testcontainers, k6 (load tests)
- Operations: Docker Compose, GitHub Actions CI, OpenTelemetry + Jaeger; Prometheus + Grafana in the benchmark
