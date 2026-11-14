# ADR-0006: Shared libraries hold contracts, with one infrastructure exception

## Status
Accepted

## Date
2026-11-14

## Context
InstaKlon is being split from a monolith into services (moderation-service
first). A service that consumes `post-uploaded` must not depend on monolith
classes, yet the producer and the consumer have to agree on the event
shape. Until now the agreement was accidental: the outbox stored the Java
class name of the event and Kafka's `__TypeId__` header carried it too, so
both sides had to have the same class in the same package.

## Decision
- `libs/` holds only cross-service **contracts**: event records, topic name
  constants and the event type registry (`libs/events`, package
  `com.instaklon.events`). No business logic and no Spring beans in
  `libs/events`; it has no runtime dependencies.
- **Logical type names.** The registry (`EventTypes`) maps a stable name to
  each event class (`post-uploaded`, `notification`). That name, not a class
  name, is stored in `outbox_events.payload_type` and sent in the
  `__TypeId__` header. The registry is the single source of truth: the
  outbox and the Kafka serializer/deserializer mappings are built from it in
  code, and an unregistered class or name is rejected (an unknown outbox row
  is set aside, as before).
- **Backward compatibility.** Flyway V18 rewrites the known class names in
  existing outbox rows to logical names. The registry also keeps each type's
  former class name as a read-only alias, so the relay still accepts rows
  written by an instance running during a rolling deploy, and the consumer
  still accepts messages already in a topic whose header holds the old class
  name. Writing always uses the logical name.
- **The one exception: `libs/outbox` (PR 3).** It is infrastructure rather
  than a contract, but it is already tested (batching, `SKIP LOCKED`,
  poison-event set-aside), and copying it into each service would mean
  fixing the same bug in several places. Only the code is shared: every
  service keeps its own `outbox_events` table in its own database (see
  `libs/outbox/README.md`). Any further library holding logic needs a new ADR.

## Alternatives considered
- **Keep Java class names on the wire and duplicate the event classes per
  service** - rejected: the packages would have to match forever, and a
  rename in one service silently breaks the others.
- **Hand-maintained `spring.json.type.mapping` in yml** - rejected: a
  second list that can drift from the code. It would need its own test to
  stay equal to the registry.
- **A schema registry (Avro/Protobuf)** - rejected for now: much more
  infrastructure than two event types justify.

## Consequences
Event classes can move or be renamed without breaking stored rows or
in-flight messages; the logical names are permanent and must never be
reused. Adding an event type is one registry entry plus its record. Services
share a `libs/events` version, so a contract change must stay backward
compatible (new fields nullable, as `authorId` and `mediaKey` on
`PostUploadedEvent` are) until every consumer is deployed.
