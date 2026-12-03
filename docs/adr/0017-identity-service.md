# ADR-0017: Accounts move into identity-service, the monolith's remainder becomes core-service

## Status
Accepted

## Date
2026-12-03

## Context
After v4 the monolith still owns accounts: registration, sign-in, refresh-token rotation, the RS256 signing key and the
JWKS that every other service reads. The same `users` table also holds what the social side needs on every request:
the username and whether the account is private. v5 is the last split of the plan: accounts go to their own service and
what is left of the monolith is renamed core-service.

## Decision

### Who owns what
- identity-service owns credentials: email, password hash, role, the username (it is chosen at registration), and the
  refresh tokens. Its own database `identity`, its own database user.
- core-service owns the social profile: user id, `is_private`, created at, and a copy of the username fed by
  `user-events`. Privacy stays in core because the follow rules and every feed read depend on it: if it lived in
  identity, core would learn a change late, and posts of an account just made private would stay visible meanwhile.
- `/api/users/me` stays in core; email and role come from the access token.

### Foreign keys to users are dropped in core
identity publishes a new user through its outbox; core learns about it some hundred milliseconds later. Requests from
that user in between must not fail on a foreign key, so core's tables no longer reference `users(id)`. Until the event
arrives the user has no username in core and is public, which is what a new account is. Checks that the database did
(the followed user exists) move into code.

### Nobody is signed out by the move
The same RSA key with the same `kid` moves to identity, so access tokens already issued stay valid. Refresh tokens and
the refresh-token secret move too, so refresh cookies keep working. Every service, core included, verifies tokens with
identity's JWKS.

### Migration in seven steps, one PR each
1. Shadow identity-service (no traffic), this ADR.
2. identity's code: register, sign in, refresh, sign out, JWKS, sign-in limits (Redis prefix `idn:`), `user-events`.
3. Core consumes `user-events`, drops the foreign keys, verifies tokens through JWKS.
4. Switch: accounts and refresh tokens copied, the key moved, `/api/auth/**` and the JWKS served by identity. The
   refresh tokens rotate on every refresh, so the copy and the switch are one deployment; the outage is measured. The
   accounts and refresh tokens travel through a Kafka topic created only for the copy and deleted once it is done, so
   password hashes do not stay in Kafka (retention is short, and the topic is removed as soon as identity has read it).
5. The monolith's account code and columns are removed.
6. The monolith is renamed core-service. The database keeps its name `instaklon`: renaming it brings risk and nothing
   else.
7. Measurement, report, `v5` tag.

### Budget for v5
The total stays at 4 CPUs and 3,072 MiB. identity-service takes 0.25 CPU from the monolith (2.0 → 1.75). Its memory
limit is the measured peak plus about 10%, as in ADR-0016; 532 MiB are free.

### Prediction (checked in step 7)
Normal load p95 11 → 11–13 ms, upload → published and like → notification unchanged, stress p95 912 → 900–1,100 ms,
all containers +300–400 MiB, registration → visible in core p50 300–700 ms, switch outage ≤ 30 s with nobody signed
out.

### What is not done
The six open items of the v4 report (cold media-service, the stress bottleneck at the gateway, unauthenticated gRPC,
media errors dead-lettering moderation events, posts left PENDING after 12 retries, Jaeger at its memory limit) are left
for a separate hardening release after v5, so that v5's measurement shows the split alone.

## Alternatives considered
- Privacy in identity, carried by `user-events`: one owner for all account data, but a privacy change would reach core
  late (see above).
- Keep the foreign keys and let core create the user row from the token on first request: needs the username in the
  token and gives the copy two writers.
- A new signing key for identity: every session would end at the switch, or both keys would have to be published for a
  token lifetime.
- Rename the database to `core_db`: no gain for the risk.

## Consequences
- Six JVMs in 3 GiB; the margins get smaller.
- A new account is briefly unknown to core; the window is measured.
- The switch has a short outage in the single-machine setup.
- After v5 every service owns its data; the only shared code is `libs/events` and `libs/contracts`.
