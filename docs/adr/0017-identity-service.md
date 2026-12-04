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
   The step is split in two PRs, because it is the only one that changes traffic:
   - **4a, dormant preparation** (no traffic changes, nothing is frozen by default): one persistent signing key shared by the
     monolith and identity, the auth freeze, the export and the import, a golden-master script that compares the two
     services' answers, and two leftovers of earlier reviews.
   - **4b, the switch:** freeze, export, verify, route `/api/auth/**` to identity, delete the topic, then point the JWKS URIs of
     the services at identity one by one (no hurry: the key is the same, so both key sets verify every token).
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
- Differs: no OpenAPI document and no Swagger (nothing generates types from this service yet; step 4b adds the document, not Swagger), and `JwtService.verify` is kept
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

#### Step 4a as built: a shared key, the freeze, the export and the import, all dormant
The gateway still sends `/api/auth/**` to the monolith and every service keeps its JWKS URI; nothing below runs until 4b triggers it.
- **One signing key.** Development and the benchmark had no persistent key (each monolith start generated one in memory), so K3 had
  no file to move. `scripts/ensure-jwt-key.sh` (called by `scripts/setup.sh` and `bench/run.sh`) writes a PKCS#8 RSA-2048 key to
  `secrets/jwt-private.pem` if it does not exist and never overwrites one; `secrets/` is gitignored. Compose mounts that one file as
  the secret `jwt_private_key` (read-only, `/run/secrets/jwt_private_key`) and sets `INSTAKLON_JWT_PRIVATE_KEY_FILE` for the monolith
  and `IDENTITY_JWT_PRIVATE_KEY_FILE` for identity; the kid is left blank on both, so both derive the thumbprint. A missing file is
  a compose error at `up` (`config` does not check it, so CI generates the key in its own step and checks it is not replaced). A
  test in each service holds the same PEM, the same expected kid and the same JWKS entry, so the two key classes cannot drift. Side
  effect: access tokens now survive a monolith restart in development. Refresh secrets already default to the same value.
- **The freeze** (`com.instaklon.identitymove`, monolith). While on, only `/api/auth/**` answers `503` with `Retry-After` (5 s,
  `INSTAKLON_AUTH_FROZEN_RETRY_AFTER`) and `{"error":"..."}`, from a servlet filter, so an invalid body or a rate limit cannot answer
  differently; the JWKS and every social endpoint work, and the frontend treats the 503 on refresh as "unreachable" and keeps the
  session. Two switches: the setting `INSTAKLON_AUTH_FROZEN` (default false; 4b sets it so that a restart stays frozen) and the
  actuator endpoint `authfreeze` on the management port (8083) only: `GET`, and `POST` with `{"frozen":true|false}`. Unfreezing is
  refused (409) while an export runs.
- **The export** (`POST /actuator/identityexport`, management port). Refused (409) unless frozen. It sends to the topic
  `identity-imports` (one partition, `retention.ms` 1 h, `segment.ms` 10 min; declared identically by the monolith and identity,
  identity also declares `.DLT` with the same retention) one run identified by a UUID run id, directly with the Kafka producer and not
  through the outbox (which would keep the hashes in a table), waiting for the acknowledgements, and returns the counts only when
  Kafka has everything. Inside one repeatable-read snapshot: every user with a password hash by id, every refresh token of those users by
  id without its successor link, then the links (`token id -> replaced_by_id`, sent last because a token points at a later row), then
  an end marker with the three counts. Times travel as epoch microseconds so the copy is exact. The event records are in
  `libs/events` (`IdentityImportedUser`, `IdentityImportedToken`, `IdentityImportedLink`, `IdentityImportEnd`) and the user record's
  `toString` leaves the hash out.
- **The import** (identity, `com.instaklon.identity.importer`). A consumer in its own group (`identity-service-import`, earliest) that
  records every run in `identity_import_runs` (V3): `RUNNING`, `DONE`, `REFUSED`, `MISMATCH`, with the counts sent and found and a
  detail. The first message of an unknown run decides: if `users` is not empty the run is `REFUSED` and all its messages are skipped
  (copied ids would collide, and `user-events` would overwrite the usernames core and notification hold). Rows are inserted with their
  ids and `ON CONFLICT (id) DO NOTHING`, so a duplicate delivery or a restart in the middle changes nothing, and a message of a finished
  run is skipped. The end marker compares the counts with the tables, moves both identity sequences past the highest id
  (`setval(pg_get_serial_sequence(...), max + 1, false)`, because explicit ids do not advance a `GENERATED BY DEFAULT` identity) and marks
  the run `DONE` or `MISMATCH`. Imported users are not published to `user-events`. `GET /actuator/identityimport` on identity's
  management port (8096) shows the last runs.
- **The golden master** `bench/auth-parity.sh` runs about twenty auth scenarios against both services, normalises tokens, ids,
  dates, cookie values and the random names, and diffs the rest (statuses, JSON, error messages, cookie attributes). The one intended
  difference, a taken username (monolith 500, identity 409), is allow-listed with its exact statuses. Bench stack only and before the
  import, because it fills identity's tables. `bench/run.sh` now starts identity and creates `identity_bench` owned by the `identity`
  role (it did neither), and also resets the consumer groups of core and identity.
- **Leftovers.** The sign-up form tells a taken username from a taken e-mail by the 409 body's `error` text; the comment in identity's
  `SecurityConfig` no longer claims the matching bcrypt strength makes copied hashes verify (the cost is stored in each hash).
- **Two rules, and why.** The bench rehearsal showed what happens when both services accept registrations after the copy: identity
  registered id 61, its `user-events` copy row took id 61 in the monolith, whose own sequence had not moved, so the monolith's next
  registration failed on `users_pkey` (500); then identity's user 62 overwrote the username of the monolith's own user 62 (the core row
  had identity's username with the other person's e-mail). Hence (a) after the export the monolith stays frozen for good (4b sets
  `INSTAKLON_AUTH_FROZEN=true`), and never do both services accept registrations; (b) a rollback first stops identity's registrations
  (route `/api/auth/**` back), then moves the monolith's `users` and `refresh_tokens` sequences past `max(id)`, and only then unfreezes.
- **Rollback before step 5.** As in (b). The monolith's own tables were not touched by the copy, but accounts created at identity
  meanwhile exist in core only as copy rows without credentials, and sessions rotated at identity are not in the monolith: those
  people must register or sign in again. After step 5 there is no way back. The topic declarations stay in the code until step 5, so
  deleting the topic at the end of 4b is undone by the next start of either service; the one-hour retention is what actually empties it.

#### Step 4b as built: the switch, accounts are served by identity-service
From here on `/api/auth/**` is answered by identity-service. The numbers of the rehearsal (outage, sign-outs) are measured by
`bench/switch-rehearsal.sh` and recorded in the report of step 7; none are claimed here.
- **Gateway.** Two routes before the monolith's catch-all, like the other services': `identity-service` for `/api/auth/**` (`GATEWAY_IDENTITY_URI`,
  default `http://localhost:8086`; only `/api/auth` and what is under it, `/api/authx` and `/api/authors` stay the monolith's) and
  `identity-service-api-docs` for the exact path `/v3/api-docs/identity`, rewritten to the service's `/v3/api-docs`. The edge treats the auth
  paths as public and the limiter counts them exactly as before (the tests of both run against an identity stub now). The gateway does
  not expose `/.well-known/jwks.json` (it never did): it fetches the key set itself from `GATEWAY_JWKS_URI`.
- **identity's API document.** identity-service publishes its own OpenAPI document (springdoc, document only, no Swagger UI) at
  `/v3/api-docs`, permitted without a token like the others: the four auth operations under the monolith's operation ids
  (`register`, `login`, `refresh`, `logout`), `AuthResponse` with its three fields required, the same `bearerAuth` scheme, no bearer
  requirement on the operations; the key set is hidden from it as the monolith's is. `IdentityOpenApiTest` holds this. The frontend's
  `gen:api` fetches it as a fifth document and joins it. Until step 5 the monolith's document still lists the same four paths, and
  `redocly join` stops on duplicate paths and operation ids ("Conflict on paths"), so `gen-api.sh` drops the monolith's `/api/auth/*`
  paths before the join: the auth types come from identity's document. The three DTO schemas (`LoginRequest`, `RegisterRequest`,
  `AuthResponse`) stay in both and are identical (same source, same `@Schema`), which the join accepts. Step 5 deletes the filter with
  the endpoints. `gen:api` needs the running stack, so it was not run for this change; `schema.d.ts` should come out unchanged.
- **Compose and the bench overlay.** The monolith gets `INSTAKLON_AUTH_FROZEN: "true"` (rule (a): after the export it never takes a
  registration again, and a restart stays frozen). Every `*_JWKS_URI` (gateway, moderation, notification, media) and the monolith's
  `INSTAKLON_JWKS_URI` point at `http://identity-service:8086/.well-known/jwks.json`. None of these need identity-service at
  startup: every verifier fetches the key set on the first token and again for an unknown `kid` (`RefreshingJwkSource` in the gateway,
  Nimbus' JWKSourceBuilder (no prefetch) elsewhere, the monolith's URI resolved on the first token), and no readiness group includes it; the gateway only
  waits for it in `depends_on` for start order, and only `/api/auth/**` needs it up (503 otherwise). The bench stack therefore starts
  already switched, and `bench/compose.pre-switch.yml` (environment values only: route to the monolith, unfrozen, key sets from the
  monolith) restores the 4a configuration for the rehearsal. `scripts/set-role.sh` now changes `identity`'s database, the one the
  role claim of a token comes from.
- **`scripts/switch-to-identity.sh`**, run once against a stack that still runs 4a, after checking out the 4b version (its header says
  so). With `-f` files or `COMPOSE_FILES`: preconditions (identity answers; a DONE run means the copy already happened and only the redeploy
  runs again; RUNNING, MISMATCH or REFUSED stops with the recovery text), build and recreate identity-service from the 4b image (idle), freeze
  (`authfreeze`), export (`identityexport`, counts printed), wait for the run to be DONE with counts equal to the export's, recreate the gateway,
  wait until it answers a login from identity-service and print the seconds since the freeze, recreate the monolith (checked: it
  comes back frozen), then moderation-, notification- and media-service one at a time, each until healthy (all verify the same key, so
  tokens stay valid), a final check, and the deletion of the `identity-imports` topics (the services declare the topic again when they
  start and its one-hour retention empties it anyway). How it tells that identity answered: an empty-body login through the gateway
  is answered 400 only by identity (the frozen monolith's filter answers 503 first), a login with a wrong password must be 401, and
  identity's own `http.server.requests` meter for `/api/auth/login` (:8096) must have risen since before the gateway was recreated.
  Recovery after a failed copy (the monolith stays frozen, none of its data was touched): `TRUNCATE refresh_tokens, users,
  identity_import_runs RESTART IDENTITY` in identity's database, then run the script again.
- **Rehearsal.** `bench/switch-rehearsal.sh <version>` starts the bench stack in the 4a configuration (`bench/run.sh --prepare-only
  --pre-switch`, which reuses the reset of the `*_bench` databases, Redis database 1 and the Kafka state), registers N users through the
  gateway and keeps their refresh cookies, starts a probe (`bench/switch_probe.py`) that every 200 ms makes one login of a fixed user, one
  refresh of the next session in turn (rotating its cookie) and one feed read, runs the switch script with the bench compose files,
  probes 30 s more, then reports in `bench/results/<version>/<timestamp>-<sha7>-switch/`: the auth outage (first to last non-2xx login
  and the 503 count), the seconds from the freeze to the first identity answer, refreshes answered 401 (a signed-out user, must be 0)
  and 503, feed errors, and how many stored sessions still refresh at the end through identity. The images are the same in both phases,
  so it measures the switch of the configuration, not a change of code.
- **The bench run.** `run.sh` needed no change for the switch itself: with the 4b compose the setup phase of `load-test.js` registers and
  signs in through the gateway, i.e. at identity-service, and the monolith (frozen) is never asked. `run.sh` already reset identity's
  database and consumer groups in 4a; Prometheus now scrapes identity too. `bench/auth-parity.sh` is a pre-switch tool (the monolith
  answers 503 on `/api/auth/**` from now on).
- **Rollback (before step 5), not scripted** (the steps are in the script's `--help`). Rule (b), in this order: route `/api/auth/**` back to
  the monolith and recreate the gateway; move the monolith's `users` and `refresh_tokens` sequences past `max(id)`; only then unfreeze
  (`authfreeze` false, `INSTAKLON_AUTH_FROZEN=false`) and put the `*_JWKS_URI` back. The cost is as in 4a: accounts opened and sessions
  rotated at identity meanwhile are not in the monolith.
- **The guard.** `IDENTITY_REQUIRE_IMPORT` (`app.import.required`, default false; docker-compose.yml sets it true, the bench overlay false)
  keeps identity-service's `/api/auth/**` at 503 with `Retry-After: 5` and `{"error":"accounts are being moved to this service, try again
  shortly"}` until `identity_import_runs` has a DONE run (the key set, the API document and the actuator are not affected). `ImportGate`
  re-reads the table at most every 3 s while closed and never again once open. The reason: a developer who pulls 4b and starts the stack
  without running the switch would have the gateway route to an EMPTY identity-service, where every refresh answers 401 (everybody is
  signed out) and a registration takes id 1, whose `user-events` copy then overwrites the username of the existing user 1 in core
  (the split-brain of 4a). A 503 is "unreachable" to the frontend, which keeps the session. `scripts/switch-to-identity.sh` works from
  both starting points: (i) the stack still on the 4a values (the normal path) and (ii) a stack already started with the 4b files (the
  monolith frozen by its setting, the gateway routing to the closed identity-service): freezing again is harmless, the export works,
  and the DONE run opens the gate. A monolith with no accounts exports 0 users / 0 tokens / 0 links, which identity-service finishes
  as DONE (tests on both sides), so `scripts/setup.sh --with-app` runs the script on a fresh clone and the README tells everyone to run it
  once after pulling this change.
- **Rehearsal numbers** (bench stack, `bench/switch-rehearsal.sh`, 20 users with live sessions, commit 1160b07): the script exited 0;
  20 users, 108 refresh tokens and 34 links were copied and the run was DONE in about 2 s with matching counts. Sign-in, registration and
  refresh were unavailable for 10.8 s (probe, first to last failed login) and 12.9 s from the freeze to the gateway answering from
  identity-service (the script's own clock). Nobody was signed out (0 refreshes answered 401, 20 of 20 sessions refresh at the end through
  identity-service), and identity-service's login meter went from 0 to 245. The rest does not keep working through the whole switch: feed
  reads failed for the roughly 8 s in which the single gateway was recreated (no answer) and briefly (7 answers of 503) while the monolith
  was recreated, so "everything else keeps working" holds outside those two restarts. The rehearsal now reports this as a measured feed
  outage rather than asserting none. Prediction (outage <= 30 s, nobody signed out): met.
- **Order (ii) rehearsed** on the bench: the 4a stack with live sessions, then a plain `up` with the 4b files and the guard on. Login,
  refresh and register answered 503 with `Retry-After: 5` and the guard's message, identity-service stayed empty, the monolith came up
  frozen. Then `scripts/switch-to-identity.sh`: 3 users and 4 tokens copied, DONE, the gateway answered from identity-service 1.6 s after
  the freeze, the old sessions refreshed with 200 afterwards, and the next registration got id 4. Its final check timed out (the first
  BCrypt login on a cold identity-service at 0.25 CPU took longer than the 3 s limit, 0.35 to 0.57 s when warm); it now retries for up to
  30 s with 10 s per try (87fc7bb).
- **Memory limit: 448 MiB** (was 512 MiB while unmeasured), by the method of ADR-0016: bench stress, 3 runs, `memory.stat` anon sampled every
  2 s for the whole run (606 samples): idle after start 380.0 MiB, peak 401.4 MiB, end 392.1 MiB, `memory.current` peak 408.7 MiB, no
  OOM kill and no restart; 401.4 + about 10% gives 448 MiB. Caveat: the bench load reaches identity-service only through the setup
  registrations and logins, so this peak is close to idle; a heavy sign-in burst (BCrypt threads and their garbage) was not measured. CPU
  stays 0.25 and the heap `-Xmx128m`. For context only, not the v5 measurement (that is step 7): the same stress runs gave a mixed p95 median of
  933 ms, an error rate of 0% and at most 2,061 MiB across the application containers.

#### Step 5 as built: the monolith's account code and columns are removed (the point of no return)
Nothing reaches the monolith's auth code any more, and this change deletes it. Behaviour for users does not change; the sections above
stay as the record of how the switch was done.
- **Monolith.** Gone: `AuthController`, `AuthService`, the refresh-token classes and the cleaner, `JwtService`, `JwtKeys` and its
  configuration, `JwksController`, `CustomUserDetailsService`, the password encoder and authentication manager, `AuthRateLimits` and
  `RateLimiter`, `TooManyRequestsException`, the whole `identitymove` package (freeze and export), the `jwt.*` block, `app.auth.frozen*`,
  `app.auth.cookie-secure`, the actuator endpoints `authfreeze` and `identityexport`, the `identity-imports` topic and the jjwt dependency.
  `SecurityConfig` permits no auth endpoint and no key set. `UserPrincipal` is built from token claims only.
- **`app.auth.jwks-uri` is required.** Blank used to mean "this application's own key set"; that key set is gone, so a blank value now
  makes the application fail at startup, naming the property and what to set (`AccessTokenVerifierConfiguration`). The other services'
  and `.env.example`'s local defaults for the key set now point at identity-service (`:8086`) instead of the monolith (`:8082`).
- **V26** drops `refresh_tokens` and `users.email`, `users.password_hash` and `users.role`. `users` is `id`, `username`, `is_private`,
  `created_at`; email and role come from the access token (`/api/users/me` is unchanged). Before V26 a rollback to the monolith's own
  sign-in was possible (step 4b); after it there is none. `UserEventConsumer`'s insert no longer writes a role.
- **identity-service.** The importer, its gate (`IDENTITY_REQUIRE_IMPORT`: with nothing left that can export, it would keep a fresh clone at
  503 for ever), the `identity-imports` topic and dead-letter declarations and the `identityimport` endpoint are removed; V4 drops
  `identity_import_runs`. `libs/events` loses `Topics.IDENTITY_IMPORTS` and the four `IdentityImport*` records, which nothing used any more.
- **Scripts and bench.** Removed: `scripts/switch-to-identity.sh`, `bench/switch-rehearsal.sh`, `bench/switch_probe.py`,
  `bench/compose.pre-switch.yml`, `bench/auth-parity.sh`, `run.sh --pre-switch`, and the monolith's freeze and key variables in the compose
  files (the key file is mounted into identity-service only). `gen-api.sh` no longer drops the monolith's `/api/auth/*` paths: there are none.
- **Tests.** About forty monolith tests made their users through the monolith's own `/api/auth/register`. They now use
  `support/TestAccounts` (src/test only): it inserts the user the way `UserEventConsumer` does (it calls its upsert) and signs a token with
  a test-only RSA key, with the claims identity issues (`iss` `instaklon`, `sub`, `email`, `role`, `iat`, `exp`; RS256; a kid), and
  `support/TestIdentity` publishes that key's set over a local HTTP server that the tests give to `app.auth.jwks-uri`. The monolith's tests of
  what moved (sign-in, refresh rotation and grace, the stored refresh tokens, the limits, the key classes, the freeze, the export) were deleted
  with the code; identity-service already held their ported counterparts. The tests of how the monolith verifies tokens stay, on the helper.

#### Step 6 as built: the monolith is renamed core-service

A rename only: no behaviour changed and no request goes anywhere different.

- **Renamed.** `services/monolith` is `services/core-service` (moved with `git mv`); its Maven artifact `instaklon` is `core-service`, so the jar
  is `core-service-*.jar`; `spring.application.name` and the `application` metric tag are `core-service` (what Jaeger and the metrics show).
  In `docker-compose.yml` and `bench/compose.bench.yml` the service `app` is `core-service` and the container `instaklon-app` is
  `instaklon-core-service`; the gateway's variable `GATEWAY_MONOLITH_URI` is `GATEWAY_CORE_URI` (default unchanged), Prometheus' job
  `instaklon` is `core-service` and scrapes `core-service:8083`. The CI image is `instaklon-core-service:ci`.
- **Old results still line up.** `bench/aggregate.py` maps the container name `instaklon-app` to `instaklon-core-service`
  (`CONTAINER_ALIASES`), so v4's row and v5's row are one row. The Prometheus values in old folders are stored under their own key names, not
  under the job, so nothing else needed mapping.
- **Deliberately kept.** The Kafka consumer group ids (`instaklon-moderation`, `instaklon-core-users`, the others): a new group id has no
  committed offsets, so the service would read its topics from the start and apply old events again. The database `instaklon` and its user,
  the Flyway history and the migrations, the Java package `com.instaklon`, the Redis key prefixes, the metric names, the Kafka topic names
  and the outbox tables: renaming any of them would be a data or compatibility change, not a rename. The token issuer `instaklon` and the
  string `monolith-notification-` that derives notification event ids (a stored identity) stay too.

### Budget for v5
The total stays at 4 CPUs and 3,072 MiB. identity-service takes 0.25 CPU from the monolith (2.0 → 1.75). Its memory
limit is the measured peak plus about 10%, as in ADR-0016: 448 MiB. The six application limits add up to 800 + 400 + 470 + 410 + 460
+ 448 = 2,988 MiB of the 3,072 MiB budget; 84 MiB are free.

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
