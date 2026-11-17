# ADR-0008: Distributed tracing with OpenTelemetry and Jaeger

## Status
Accepted

## Date
2026-11-17

## Context
After [ADR-0007](0007-extract-moderation-service.md) one upload crosses two services and two Kafka topics:

```
POST /api/posts -> posts + outbox row (one tx) -> relay -> post-uploaded -> moderation-service
  -> Garage + NudeNet -> result + outbox row (one tx) -> relay -> post-moderated -> monolith consumer
```

When an upload is slow or stuck, logs and metrics of each service say little about where the time went or which hop
failed. We want one trace per upload, visible in one place.

Two things make this harder than "turn tracing on":

1. Kafka carries trace context only if the producer and consumer are instrumented (a `traceparent` header).
2. **The outbox breaks the context.** The request writes a row and returns; the relay sends it up to a poll interval
   later from its own thread, where no trace is active. A producer span created there would start a new trace, so the
   trace would split in two at every outbox, which is exactly where the interesting delay is.

## Decision
- **Spring Boot's own tracing support** in both services: `spring-boot-starter-opentelemetry` (Micrometer Observation
  bridged to OpenTelemetry, spans exported over OTLP/HTTP). Kafka observation is switched on for templates and
  listeners (`spring.kafka.template.observation-enabled`, `spring.kafka.listener.observation-enabled`), so records carry
  the W3C `traceparent` header and consumers continue the trace.
- **The outbox stores the trace context.** `outbox_events` gets a nullable `trace_parent` column (a W3C `traceparent`
  string). `OutboxPublisher` writes the current context into it; `OutboxRelay`, when it sends a row, makes that stored
  context current around `KafkaTemplate.send`, so the producer span is a child of the span that wrote the row and the
  record's `traceparent` header has the original trace id. Rows without a context (written outside a trace, older
  rows) start a new trace when sent.
- **PendingPostSweeper starts a new trace.** The sweeper re-asks from its own thread, with no active trace, so the new
  `post-uploaded` row has no `trace_parent`. This is intended: a repeat minutes later is a new attempt, not part of the
  original request, and linking them would make one trace span minutes to hours. `TracingIntegrationTest` pins it.
- **The library stays free of a hard tracer dependency.** `libs/outbox` depends on Micrometer Tracing's API
  (`io.micrometer:micrometer-tracing`) as an optional dependency, behind a small `OutboxTracing` interface. The Micrometer
  implementation is registered only when that API is on the classpath; otherwise `OutboxTracing.NONE` captures nothing.
  It does not depend on OpenTelemetry or on any exporter. The context is kept as a plain `traceparent` string, so any
  bridge (OTel, Brave) works.
- **Each service adds the column in its own Flyway migration** (monolith `V19`, moderation-service `V2`); the library
  never creates tables ([ADR-0006](0006-shared-libraries-hold-contracts.md)).
- **Sampling and export are configuration.** Sampling defaults to 100% for development
  (`INSTAKLON_TRACING_SAMPLING`), the collector is `INSTAKLON_OTLP_TRACES_ENDPOINT` (default
  `http://localhost:4318/v1/traces`; the containers use `http://jaeger:4318/v1/traces`). Tests keep tracing on but
  export nothing (`management.tracing.export.otlp.enabled=false`). The OTLP metrics and log exporters that the starter
  brings are switched off: metrics go to Prometheus, and Jaeger takes traces only.
- **Jaeger** (`jaegertracing/jaeger:2.22.0`, pinned) runs in `docker-compose.yml` with in-memory storage: UI on 16686,
  OTLP/HTTP on 4318. `scripts/setup.sh` starts it with the rest of the infrastructure.
- **The benchmark runs untraced.** `bench/compose.bench.yml` sets sampling to 0 and keeps Jaeger out, so v1 numbers are
  comparable with v0, which had no tracing.
- **The OTLP exporter uses the JDK HTTP sender.** The default sender (okhttp 5) shares packages and okio with the
  okhttp 4 that the MinIO client brings, and exporting failed with `NoSuchMethodError`. `opentelemetry-exporter-sender-jdk`
  replaces it in both services.

## Alternatives considered
- **Propagate only through Kafka headers, without storing the context in the outbox.** Simplest, and wrong where it
  matters: the relay has no active trace, so the trace splits at the outbox. Rejected; the stored column is the whole
  point.
- **Zipkin / Brave.** Works, but Boot 4 puts OpenTelemetry first, Jaeger takes OTLP natively, and OTLP is what the rest
  of the ecosystem (collectors, other backends) accepts. Nothing here ties us to Zipkin's format.
- **The OpenTelemetry Java agent (auto-instrumentation).** No code or dependency changes, but it is a second moving
  part in every run configuration (including `spring-boot:run` and tests), its instrumentation is invisible in the
  repository, and it would not know about the outbox either: the same split would remain, with no clean place to fix it.
- **Storing the context in the event payload.** Mixes transport metadata into the contract in `libs/events`
  ([ADR-0006](0006-shared-libraries-hold-contracts.md)) and changes every event class. A column on the outbox row keeps
  it infrastructure.
- **A span link instead of a parent for the relay's send.** Would keep traces short, but the outbox delay would then
  not appear inside the upload's trace, which is what we want to see.

## Consequences
- One more nullable column on each `outbox_events`; rows written before the migration simply have none.
- A little overhead per request and per Kafka record (span creation, header injection). It is why the benchmark runs
  with sampling 0. Unsampled work still creates cheap no-op spans and adds a `traceparent` header with the sampled flag
  off.
- The trace is only as complete as the instrumentation: HTTP requests, Spring Security filters and Kafka sends and receives show up; the
  calls moderation-service makes to Garage (MinIO client) and to NudeNet (a hand-built `RestClient`) are not
  instrumented yet and appear as time inside the consumer's span.
- Jaeger storage is in memory: traces disappear on restart. Fine for development; a real deployment needs a storage
  backend and tail-based or lower sampling.
- Replaying a stored `traceparent` makes the producer span a child of a span that has long ended. That is normal for
  asynchronous work and shows up in Jaeger as a gap, which is the outbox delay.
