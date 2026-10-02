# ADR-0002: PostgreSQL as primary database

## Status
Accepted

## Date
2026-10-02

## Context
Core domain data — users, posts, follow relationships, likes, comments —
is inherently relational. A feed query joins post + user + follow; engagement
counters (like counts) need transactional guarantees to avoid lost updates
under concurrent writes.

## Decision
Use PostgreSQL as the primary data store, with Flyway-managed migrations.

## Alternatives considered
- **MongoDB** — rejected: no join support strong enough for follow-graph /
  feed queries, and no cross-document transaction guarantees as simple as
  PostgreSQL's. Would require denormalization that complicates consistency
  for counters and relationship data.

## Consequences
Schema is explicit and versioned via Flyway from the start. Relational
modeling (foreign keys, indexes on `follower_id`/`followee_id`, post
timestamps for feed ordering) is required for the follow/like/comment
tables early on.
