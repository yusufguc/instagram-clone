# ADR-0011: Token validation and request limits at the gateway

## Status
Accepted

## Date
2026-11-18

## Context
ADR-0009 put one entry point in front of the monolith and ADR-0010 made access tokens verifiable without the signing
key. This step uses both: the gateway now decides who is calling before a request reaches any service, limits how often
a caller may ask, and continues the trace into the monolith (ADR-0008).

## Decision
- **The gateway validates access tokens.** It uses Spring Security's reactive OAuth2 resource server with a
  `NimbusReactiveJwtDecoder` fed by the monolith's JWKS (`GATEWAY_JWKS_URI`, default
  `http://localhost:8082/.well-known/jwks.json`, fetched directly and never through a route). It never holds a private
  key. RS256 only; `iss` must be `instaklon`; `exp` is checked with zero clock skew, like the monolith's parser.
  A missing, malformed, expired, tampered, HS256, `alg: none` or wrong-issuer token on a protected path is answered with
  an empty `401` (the monolith's own shape, which the frontend refreshes on) and is not forwarded. The 401 carries CORS
  headers, otherwise the browser could not read it.
- **Public paths mirror the monolith's `permitAll` list** for the paths the gateway routes: `/api/auth/**`,
  `/swagger-ui/**`, `/swagger-ui.html`, `/v3/api-docs/**` (derived from the monolith's `SecurityConfig`; `/error`, the JWKS
  and actuator are not routed). On those paths the gateway does not look at the Authorization header at all, which is what
  the monolith does (a bad token there is ignored). CORS preflights and paths the gateway does not route (they end in its
  404) also need no token. Everything else under `/api` requires a valid token. Roles (`/api/admin/**`) stay with the
  monolith: the gateway learns who the caller is, not what they may do.
- **Defence in depth.** The Authorization header is forwarded unchanged and the monolith validates the token again. A
  token the gateway still trusts from its cached keys but the monolith no longer accepts (for example after the monolith
  restarted with a new key) is refused by the monolith with 401.
- **Unknown `kid` triggers a JWKS refetch, with a cooldown.** Spring's built-in decoder already refetches on an unknown key
  id, but with no limit: 200 tokens with made-up key ids caused 200 fetches (shown by a test before the change). The
  gateway therefore uses its own key source (`RefreshingJwkSource`): a token whose key id is not cached makes it fetch the
  set again, but not more often than `GATEWAY_JWKS_MIN_REFETCH_INTERVAL` (default 5 s), concurrent needs share one fetch,
  and the cached set expires after `GATEWAY_JWKS_CACHE_TTL` (default 5 min) so a key the monolith dropped does not stay
  trusted until the gateway restarts. A failed fetch keeps serving the last known set. With no usable keys at all the
  answer is `503`, not `401`: the frontend treats only a 401 as "signed out". A development monolith that restarts with a
  new generated key therefore costs the gateway one refetch, not a restart. Cost of the cooldown: for up to 5 seconds after
  any fetch, a legitimate token with a brand-new key id is answered 401 (the frontend refreshes and succeeds a moment later).
- **Request limit in Redis, keyed by user, else by address.** Spring Cloud Gateway's `RedisRateLimiter` (token bucket, Lua
  script) in a global filter. The key is `user:<sub>` for a request the edge has just authenticated and
  `ip:<address>` for everyone else, including a token on a public path (it was not verified). The address is the one the
  gateway's connection came from; `X-Forwarded-For` is read only when that connection is in the existing
  `trusted-proxies` setting (default: nobody) and then only the entries the proxies appended, from the right. The stock
  `RequestRateLimiter` filter was not used: it answers an empty 429 without `Retry-After` and takes one limit per route,
  while the monolith's 429 has a JSON body and `Retry-After` and users and addresses need different limits. Refused
  requests get `429`, `Retry-After` (seconds until one token exists, at least 1), `{"error": ...}` and the
  `X-RateLimit-*` headers. Refused requests are not forwarded. The monolith's login and registration limits are unchanged.
- **Redis down means requests pass.** `RedisRateLimiter` fails open; the Redis timeouts are short (connect 500 ms, command
  250 ms) and the client rejects commands while disconnected, so an outage costs requests nothing noticeable.
- **Limits.** Defaults, all overridable by environment: users 100 requests/s, burst 200 (`GATEWAY_RATE_LIMIT_USER_*`);
  addresses 50 requests/s, burst 100 (`GATEWAY_RATE_LIMIT_IP_*`). Arithmetic from `bench/load-test.js`: the mixed
  scenario peaks at 150 iterations/s (1500 in stress mode) of 1 to 2 requests (about 1.15), spread over 50 users: about
  3.5 requests/s per user normally and about 35/s per user in stress. The polling pipelines add up to 5 requests/s per
  waiting iteration on one of 10 posters or owners: at most about 30/s per user even if 6 are waiting. The busiest user is
  therefore about 65/s in stress, below 100/s, and the burst of 200 absorbs spikes. Unauthenticated bench traffic is the
  50 sequential registrations of the setup (bcrypt makes it a few per second), far below 50/s. `RateLimitDefaultsTest`
  fails if the shipped defaults drop below the benchmark's peak.
- **Tracing.** The gateway has the same OpenTelemetry starter and variables as the other services
  (`INSTAKLON_TRACING_SAMPLING`, `INSTAKLON_OTLP_TRACES_ENDPOINT`). It starts a trace (or continues the caller's) and sends
  `traceparent` to the monolith, so one trace holds spans of `api-gateway` and `instaklon`.

## Alternatives considered
- **Validate only in the monolith.** Rejected: unauthenticated traffic would reach the services and the edge could not
  limit by user.
- **Spring's `withJwkSetUri` decoder as is.** Rejected: no refetch limit (see above) and no expiry of the cached set.
- **A servlet-style per-process in-memory limiter.** Rejected: gateway instances would not share counts.
- **Rate limiting before authentication.** Not done: the limiter runs after the security filters, so a flood of
  requests with bad tokens is answered 401 and is not counted. Those answers are cheap (no upstream call, no Redis); the
  cost of counting them would be a Redis call per rejected request.

## Consequences
- The gateway depends on the monolith's JWKS being reachable at least once; afterwards it keeps working from its cache.
- A role change or a revoked user is still only seen at the next token (ADR-0010); the gateway adds no new staleness.
- Two layers check every token, so a bug in either must be matched in the other to let a bad token through.
- The public-path list is a copy of the monolith's: when one changes, so must the other.
- Redis is now shared by the monolith and the gateway; the gateway fails open when it is gone.
- In production the benchmark and any real traffic should be given limits from measurement, not these defaults.
