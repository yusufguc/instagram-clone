# ADR-0010: RS256 access tokens and a JWKS endpoint

## Status
Accepted

## Date
2026-11-17

## Context
Access tokens were signed with HS256: one shared secret both signs and verifies. That was fine while only the monolith
looked at tokens. The api-gateway (ADR-0009) and later services need to verify tokens as well, and a service that can
verify an HS256 token can also mint one. Handing the secret to every service would make each of them able to forge an
admin token, and one leaked service would be enough to compromise all of them.

The monolith also looked the user up on every authenticated request (through a 60 second Redis cache) only to learn the
user's id and role, which now fit in the token.

## Decision
- **Access tokens are signed with RS256 (RSA 2048) and carry a `kid` header.** Claims: `sub` = user id (string),
  `email`, `role`, `iss` = `instaklon`, `iat`, `exp` (15 minutes, unchanged). Validation checks the signature, the
  algorithm (RS256 only), the issuer and the expiry. Old HS256 tokens fail validation and are answered with 401, so the
  frontend's normal refresh-on-401 path replaces them; nothing in the frontend changes.
- **The private key never lives in the repository.** In production it is a PKCS#8 PEM given as
  `INSTAKLON_JWT_PRIVATE_KEY` (content) or `INSTAKLON_JWT_PRIVATE_KEY_FILE` (path). `INSTAKLON_JWT_KEY_ID` names it;
  when unset the `kid` is a SHA-256 thumbprint of the public key. When no key is configured (development, tests) the
  monolith generates an in-memory key at startup and logs a WARN: tokens die with the process, which costs a user at
  most one automatic refresh.
- **Rotation without downtime.** `INSTAKLON_JWT_PREVIOUS_PUBLIC_KEYS` (or `..._FILE`) holds one or more public-key PEMs.
  They are published in the JWKS and accepted for verification, never used for signing. Roll out the new private key
  with the old public key listed, wait one access-token lifetime (15 minutes), then remove the old public key.
  This replaces `jwt.previous-secret` for access tokens. `jwt.secret` stays: it still derives the HMAC proof of the
  refresh-token cookie, which is unchanged.
- **`GET /.well-known/jwks.json`** on the monolith serves the public keys (current and previous) with `kty`, `use`,
  `alg`, `kid`, `n`, `e`; no private parameter. It is unauthenticated and is not routed through the gateway yet.
- **No per-request user lookup.** The authentication filter builds the principal (id, email, role) from the verified
  claims. `CachedUserLookup` and its `authUsersByEmail` cache are removed.
- **The monolith's actuator moves to a management port** (`INSTAKLON_MANAGEMENT_PORT`, default 8083), like the
  gateway's. It is not routed, is published on the host's loopback only in compose, and needs no token there. The public
  port serves no actuator. Prometheus scrapes `app:8083` without credentials, which removes the admin-token plumbing from
  the benchmark.

## Alternatives considered
- **Keep HS256 and share the secret.** Rejected: every verifier could mint tokens, and the secret would spread.
- **ES256 (ECDSA).** Smaller tokens and faster signing, and a fine choice. RS256 was chosen for the widest library and
  gateway support; the decision is cheap to revisit because the `kid` and JWKS mechanics are the same.
- **An external identity provider (Keycloak and similar).** Too much for this step. A dedicated identity-service comes
  later in the series.
- **Keep the user cache and add claims.** Rejected: the cache existed only to supply what the claims now carry.

## Consequences
- Tokens are larger (an RSA signature is 256 bytes) and verification is slightly slower than HMAC.
- A request needs no database or Redis call to authenticate.
- **A role change applies at the next token**, at most 15 minutes later (`scripts/set-role.sh` says so). A deleted or
  demoted user keeps working until their access token expires; refresh checks the database.
- Key management becomes an operational duty: generate, store, rotate.
- Restarting a development monolith without a configured key invalidates its tokens.
- Anything that can reach the management port can read metrics: it must stay off the network.
