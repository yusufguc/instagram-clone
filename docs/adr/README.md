# Architecture Decision Records

This directory records the architecturally significant decisions for
InstaKlon, using the lightweight ADR format (Michael Nygard's template:
Status, Context, Decision, Alternatives considered, Consequences). Each
decision is numbered and immutable once accepted — if a decision changes
later, a new ADR supersedes the old one rather than editing it in place.

## Index

| ADR | Title |
|-----|-------|
| [0001](0001-monolith-with-feature-packages.md) | Monolith with feature-based package structure |
| [0002](0002-postgresql-as-primary-database.md) | PostgreSQL as primary database |
| [0003](0003-async-moderation-via-kafka.md) | Async moderation pipeline via Kafka |
| [0004](0004-self-hosted-nsfw-model.md) | Self-hosted open-source NSFW model |
| [0005](0005-garage-instead-of-minio.md) | Garage instead of MinIO for object storage |
| [0006](0006-shared-libraries-hold-contracts.md) | Shared libraries hold contracts, with one infrastructure exception |
| [0007](0007-extract-moderation-service.md) | Extract automatic moderation into moderation-service |
| [0008](0008-distributed-tracing.md) | Distributed tracing with OpenTelemetry and Jaeger |
| [0009](0009-api-gateway.md) | API gateway in front of the monolith |
| [0010](0010-rs256-access-tokens-and-jwks.md) | RS256 access tokens and a JWKS endpoint |
| [0011](0011-edge-authentication-and-rate-limit.md) | Token validation and request limits at the gateway |
| [0012](0012-admin-review-in-moderation-service.md) | The admin review queue moves to moderation-service |
| [0013](0013-notification-service.md) | Notifications move into notification-service |
| [0014](0014-media-service.md) | Media moves into media-service, behind the first synchronous service call |
| [0015](0015-memory-budget-without-swap.md) | Memory budget without swap |
| [0016](0016-memory-budget-3-gib.md) | Application memory budget of 3 GiB from v4 |
| [0017](0017-identity-service.md) | Accounts move into identity-service, the monolith's remainder becomes core-service |
