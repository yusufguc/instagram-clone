# ADR-0001: Monolith with feature-based package structure

## Status
Accepted

## Date
2026-10-02

## Context
The project will eventually be split into microservices (Phase 4 of the
roadmap). Starting with full microservices now would add operational
overhead (service discovery, inter-service auth, distributed transactions)
that isn't justified before the domain model has even stabilized. But the
internal package structure of the monolith matters a lot for how painful
that eventual split will be.

## Decision
Build a single Spring Boot monolith. Organize code by feature/module
(`com.instaklon.user`, `.post`, `.moderation`, `.media`, `.engagement`,
`.notification`) instead of by technical layer, so each module's
controller/service/repository/dto live together and can be lifted out into
its own service later with minimal re-wiring.

## Alternatives considered
- **Full microservices from day one** — rejected: too much infrastructure
  overhead (service mesh, distributed tracing, inter-service contracts)
  before the domain model even stabilizes; explicitly out of scope per the
  project brief.
- **Layer-based packages** (`controller/`, `service/`, `repository/`) —
  rejected: faster to start with, but extracting one domain into a
  microservice later means pulling pieces out of every layer package,
  which is error-prone and leaves module boundaries unclear in the
  meantime.

## Consequences
Modules must not reach directly into each other's repositories/entities;
cross-module calls go through a module's public service interface (or,
later, domain events), so splitting a module out doesn't ripple through
every other module.
