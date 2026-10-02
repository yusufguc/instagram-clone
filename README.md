# InstaKlon

Instagram clone — a learning-focused full-stack project. Backend is a
Spring Boot monolith (to be split into microservices in Phase 4), built
around an async NSFW/nude-content moderation pipeline. Frontend (React +
TypeScript) is added last, after the backend and DevOps layers are done.

## Overview

- User: sign-up/login, JWT + refresh token, profile, follow/follower relation
- Post: photo/caption sharing, feed, hashtags
- Moderation: automatic NSFW/nude content check before publishing (async)
- Media: MinIO (S3-compatible) — original + thumbnail, pre-signed URL
- Engagement: likes, comments, trending/discover via Redis sorted set
- Notification: async notifications via Kafka (follow, like, comment)
- Infra: PostgreSQL, Redis, Flyway, OpenAPI, Testcontainers

Load target: ~12 rps average, ~100-200 rps peak (to be proven with k6).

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

## Architecture

```mermaid
flowchart LR
    Client -->|HTTP| API

    subgraph API["Spring Boot Monolith"]
        User
        Post
        Moderation
        Media
        Engagement
        Notification
    end

    API --> PG[(PostgreSQL)]
    API --> Redis[(Redis<br/>trending/discover)]

    Post -->|store image| MinIO[(MinIO)]
    Post -->|publish PostUploaded| Kafka[(Kafka)]

    Kafka --> Worker["Moderation Worker"]
    Worker -->|classify image| NSFW["NSFW Model Service<br/>(STUB: always SAFE, for now)"]
    NSFW -->|SAFE / FLAGGED / REJECTED| Worker
    Worker -->|publish ModerationResult| Kafka
    Worker -->|update status| PG

    Kafka --> NotifConsumer["Notification Consumer"]
    NotifConsumer -->|async notify| Client
```

Post status flow: `PENDING → PUBLISHED | FLAGGED | REJECTED`. `FLAGGED`
posts wait in an admin review queue (see user stories 10-11); an admin
decision moves them to `PUBLISHED` or `REJECTED`.

## ADRs

- [ADR-0001: Monolith with feature-based package structure](docs/adr/0001-monolith-with-feature-packages.md)
- [ADR-0002: PostgreSQL as primary database](docs/adr/0002-postgresql-as-primary-database.md)
- [ADR-0003: Async moderation pipeline via Kafka](docs/adr/0003-async-moderation-via-kafka.md)
- [ADR-0004: Self-hosted open-source NSFW model](docs/adr/0004-self-hosted-nsfw-model.md)

## Tech Stack

- Backend: Spring Boot, PostgreSQL, Redis, Kafka, MinIO, Flyway, OpenAPI
- Test: Testcontainers, k6 (load testing)
- Frontend: React, TypeScript, Vite (added last)
- DevOps: Docker, Kubernetes, Terraform, Ansible, CI/CD, Monitoring

## Roadmap

The detailed sprint/day roadmap is kept in `plan.md` (not part of this repo,
local tracking only).
