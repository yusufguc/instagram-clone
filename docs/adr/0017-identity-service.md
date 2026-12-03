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

#### Step 2 as built: the auth API, the key set and the sign-in limits
identity-service now serves the monolith's auth API on :8086; nothing routes there (the gateway, every JWKS URI and the
monolith's own auth code are untouched), so the traffic is the same as after step 1.
- Ported, not redesigned: `POST /api/auth/register` (201), `/login`, `/refresh`, `/logout` (204) with the same request and
  response JSON (`accessToken`, `userId`, `username`), statuses, error bodies and refresh cookie (`refresh_token`,
  `HttpOnly`, `SameSite=Strict`, `Path=/api/auth`, 7 days). Refresh rotation is the monolith's code: a grace period in which
  a lost reply is answered with the same successor, reuse after it revokes the chain (and the revocation survives the
  refusal), the row is locked on lookup, and the token is `<id>.<HMAC(id, nonce)>` under `jwt.secret` with `jwt.previous-secret`.
  The cleaner runs on the same schedule.
- Access tokens: `JwtKeys`, `JwtKeysConfiguration`, `JwtService` and `GET /.well-known/jwks.json` are the monolith's classes: RS256,
  claims `sub`, `email`, `role`, `iss=instaklon`, `iat`, `exp` (15 minutes), the `kid` the thumbprint unless configured,
  the key as PEM content or file, previous public keys published. The `jwt.*` properties keep their names; the variables are
  `IDENTITY_JWT_*`. With no key configured an in-memory key is generated, which is fine while nothing routes here.
- Passwords: `new BCryptPasswordEncoder()` as in the monolith (strength 10), so the hashes copied in step 4 verify.
- Limits: `AuthRateLimits` and `RateLimiter` with the same limits, windows and fail-open behaviour, in Redis under the prefix
  `idn:` (the monolith's is `ratelimit:`, so the counters of the two never meet). The client address comes from
  `X-Forwarded-For` only when the request comes from a trusted proxy, with the monolith's list.
- `user-events`: registration writes the user and `UserEvent(id, username)` in one transaction (outbox V2, key = user id),
  the relay of `libs/outbox` sends it. identity declares the topic with exactly the monolith's and notification-service's
  settings (compacted, 1 partition, 1 replica), so the three declarations agree whichever service starts first.
- Security: only `/api/auth/**`, `/error` and the key set are open; everything else on :8086 is denied (401, no token is
  checked here), and actuator stays on :8096.
- Differs: no OpenAPI document and no Swagger (nothing generates types from this service yet), and `JwtService.verify` is kept
  although identity itself only signs, because the ported tests use it (consumers verify through the key set). Unlike the monolith (an unhandled
  constraint violation, a 500), identity answers 409 `{"error":"username already taken: ..."}` for a taken username, also
  when two registrations race and only the unique constraint refuses the second.
- Tests: the monolith's tests for what moved, ported, plus a compatibility test (a token issued with a configured key is
  accepted by a decoder that knows only the published key set, with the claims, header and key set shape asserted) and a
  hash test (a hash made by the monolith's encoder, and one made by another bcrypt implementation, verify in login).

#### Step 3 as built: core reads users from `user-events`, loses the foreign keys, verifies through the key set
The monolith's behaviour does not change: it still serves `/api/auth/**`, signs tokens with its own key and publishes its JWKS.
What changes is how it learns and checks users.
- **The copy.** `UserEventConsumer` (consumer group `instaklon-core-users`, earliest offset, so a new group rebuilds the copy from the
  compacted topic) upserts `users` by id: a missing row is inserted (public, role USER, `created_at` = now, since the event has no
  date), an existing row only gets the username, and only if it differs. Email, password hash, privacy and role of an existing row
  are never written from the event, so the monolith consuming its own registrations, or any message twice, changes nothing. Errors
  follow the shared policy of `libs/outbox` like the other consumers: an unreadable message goes to `user-events.DLT` at once, a
  failing write is retried with the usual back-off and then dead-lettered (the monolith declares the DLT, identically to the others).
- **V25.** `users.email` and `users.password_hash` become nullable (a row from an event has neither; registrations through the
  monolith still write both). The foreign keys to `users(id)` are dropped from `posts.user_id`, `follows.follower_id`,
  `follows.followee_id`, `likes.user_id`, `comments.user_id` and `moderation_decisions.admin_user_id` (the Postgres default names
  `<table>_<column>_fkey`). `refresh_tokens.user_id` keeps its key until step 5 removes the table, and the archived `notifications`
  table is left as it is. Indexes are unchanged.
- **Checks moved into code.** Where the user id comes from the token nothing is checked: the token proves the account exists, and
  core may not have the copy yet. Where it comes from the request, the code already answered 404 through `findById` and now a test
  holds each: follow (the followed user), the follower and following lists, the profile and its posts, unfollow (no follow row),
  like and comment (the post), approving or rejecting a follow request (the request). Reading code that joined a follow to a user
  tolerates a missing copy: the pending-request list and the follower/following lists leave out an entry whose user core has not
  heard of yet, and show it once the event has arrived. `GET /api/users/me` and the privacy change answer with the email and role of
  the token (the row may have neither).
- **Verifying.** `AccessTokenVerifier` decodes with Nimbus over a JWKS URI (RS256 only, issuer `instaklon`, no clock skew, the key set
  fetched again for an unknown `kid` at most every `INSTAKLON_JWKS_MIN_REFETCH_INTERVAL`, 5 s, and trusted for
  `INSTAKLON_JWKS_CACHE_TTL`, 5 min), the same construction as notification-service. `INSTAKLON_JWKS_URI` defaults to the monolith's
  own `http://localhost:<its port>/.well-known/jwks.json`, resolved on the first token because the port is only known once the server
  runs; compose and the benchmark set it to `http://localhost:8082/.well-known/jwks.json` explicitly, the container's own port, so
  verifying needs no DNS. Step 4 sets it to identity-service. The principal is the same (id, email, role from the claims) and an
  invalid token is the same 401; a token that cannot be checked because the key set is unreachable is a 503, as in
  notification-service, so the frontend does not take it for "signed out". `JwtService` only signs now. One difference to the
  in-process check: a token is matched to a key by its `kid`, where the old parser tried every key, so a previous public key must
  carry the `kid` its tokens were issued with (the default, the thumbprint, does).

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
