# ADR-0009: API gateway in front of the monolith

## Status
Accepted

## Date
2026-11-17

## Context
The browser talks to one address, `http://localhost:8080`, which today is the monolith. More services are coming
(moderation-service already exists, and the admin review queue moves there next), and every one of them would otherwise
need its own copy of the things that belong at the edge:

- **CORS**: today the monolith answers preflights and decorates responses; a second public service would repeat it.
- **Authentication**: every service would parse tokens and decide what an anonymous request may do.
- **Limits**: login and registration limits live inside the monolith, keyed by the caller's address. Behind any proxy
  that address is the proxy's, unless the proxy says who the caller was and the service believes it.

We want one entry point where these are handled once, without changing what the browser sees.

## Decision
- **A new service, `services/api-gateway`, built on Spring Cloud Gateway** (reactive, WebFlux server). All browser
  traffic goes through it; it routes `/api/**`, `/swagger-ui/**` and `/v3/api-docs/**` to the monolith and keeps the path
  unchanged. Actuator stays on each service and is not routed.
- **Ports.** The gateway takes `:8080`, the address the browser already uses, so the frontend does not change. The
  monolith moves to `:8082`; moderation-service stays on `:8081`.
- **Boot 4.0.9 and Spring Cloud 2025.1.4 for the gateway only.** Spring Cloud has no GA release for Boot 4.1 yet
  (2026.0.0 is a release candidate). The gateway module therefore has its own parent (`spring-boot-starter-parent`
  4.0.9) and imports `spring-cloud-dependencies` 2025.1.4, whose BOM declares exactly that Boot version. It does not
  inherit the repository's parent and depends on none of the libraries or the monolith. It moves to 4.1 and Spring Cloud
  2026.0 once that is GA.
- **CORS lives only in the gateway** (same `INSTAKLON_CORS_ALLOWED_ORIGINS`, same rules, credentials on for the refresh
  cookie). The monolith no longer configures CORS, so a response never carries duplicate CORS headers.
- **The monolith trusts forwarded headers only from trusted proxies.** The gateway sends `X-Forwarded-For` and
  `X-Forwarded-Proto` (and replaces, not appends to, a client-supplied `X-Forwarded-For`, because it is the edge). The
  monolith runs Tomcat's `RemoteIpValve` (`server.forward-headers-strategy=native`) with an explicit
  `internal-proxies` pattern: loopback and the private ranges Docker uses. A request from any other source address has
  its forwarded headers ignored, so `getRemoteAddr()` (the key of the login and registration limits) is the real
  caller, not whatever a client typed. Limit of this choice: in local development the gateway and every `curl` come
  from loopback, so everything is "trusted" there and a forwarded header can be forged from your own machine. That is
  acceptable on a laptop and is not a production configuration: in production the pattern must list only the gateway.
- **The monolith must only be reachable through the gateway.** In compose the monolith is published on the host's
  loopback only (for health checks and the benchmark), never on the network.
- **The next steps of this series** build on the gateway: RS256 tokens with a JWKS endpoint in the monolith; the gateway
  validating tokens through that JWKS **and** each service validating again (defence in depth: a service must not trust
  that nothing else can reach it); a Redis-backed request limiter at the gateway; tracing through the gateway; the admin
  review queue moving to moderation-service.

## Alternatives considered
- **No gateway; the browser calls each service.** Rejected: CORS, token checks and limits would be repeated per service,
  and the browser would have to know the service layout.
- **nginx, Envoy or Kong as the edge.** Rejected: JWT/JWKS validation and the request limiter would live outside the
  Java and Spring stack this series teaches and tests with the rest of the code. They are valid production choices; the
  decision is about what this project is for.
- **Spring Cloud 2026.0 (release candidate) on Boot 4.1.** Rejected: not GA. Running a pre-release at the edge for the
  sake of one version number is a worse trade than a second Boot version for a while.
- **The MVC flavour of Spring Cloud Gateway.** Rejected: the reactive one is the established, documented one and the
  gateway only forwards bytes; blocking threads waiting on upstream calls is exactly what it should avoid.

## Consequences
- One more hop and one more JVM on every request (measured in the v2 benchmark, with its own resource budget).
- A second Spring Boot version (4.0.9) in the repository until Spring Cloud supports 4.1.
- The monolith is only safe to expose through the gateway: its forwarded-header trust and its (later) token trust assume
  that. Compose does not publish it on the network; a real deployment must not either.
- The gateway's actuator is on a separate management port (8090, `GATEWAY_MANAGEMENT_PORT`) that is not routed, so the
  public port serves no metrics. Compose publishes it on the host's loopback only.
- Rate limits keyed by address are only as honest as the trusted-proxy list.
