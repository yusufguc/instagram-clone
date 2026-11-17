# instaklon-outbox

A transactional outbox for Spring Boot services. It is the one library under `libs/` that holds code rather than
contracts (see [ADR-0006](../../docs/adr/0006-shared-libraries-hold-contracts.md)): the code is shared, **the table is
not**. Every service creates `outbox_events` in its own database.

## What it does

- `OutboxPublisher.publish(topic, key, event)` writes the event to `outbox_events` and joins the caller's transaction,
  so the event is saved or discarded together with the change that causes it. It never waits on Kafka. The event class
  must be registered in `com.instaklon.events.EventTypes`; the row stores the logical type name.
- `OutboxRelay` polls the table on its own daemon thread (started and stopped with the application), sends rows to
  Kafka through the application's `KafkaTemplate`, and stamps `sent_at` only after Kafka acknowledges.

Guarantees:

- **At least once.** A crash between the acknowledgement and the stamp sends the row again, so consumers must be
  idempotent.
- **Ordered per round.** A batch stops at the first failure; that event and everything after it are retried in order.
- **`FOR UPDATE SKIP LOCKED`.** Several instances of a service can run a relay against the same table without waiting
  on or duplicating each other's rows.
- **Poison rows are set aside.** A row that can never be sent (unknown type, unreadable payload) gets `failed_at` and
  `failure` and no longer blocks the rows behind it.
- **Cleanup.** Sent rows are deleted after `app.outbox.keep-sent`.

## Using it

1. Add the dependency:

   ```xml
   <dependency>
       <groupId>com.instaklon</groupId>
       <artifactId>instaklon-outbox</artifactId>
       <version>${project.version}</version>
   </dependency>
   ```

   The service also needs Spring Boot JPA, Kafka (a `KafkaTemplate<String, Object>`) and a transaction manager, as any
   JPA + Kafka service already has.

2. Create the table in the service's own Flyway migration (this is the current, final schema):

   ```sql
   CREATE TABLE outbox_events (
       id BIGSERIAL PRIMARY KEY,
       topic VARCHAR(100) NOT NULL,
       event_key VARCHAR(100) NOT NULL,
       payload_type VARCHAR(200) NOT NULL,
       payload TEXT NOT NULL,
       created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
       sent_at TIMESTAMPTZ,
       failed_at TIMESTAMPTZ,
       failure VARCHAR(500),
       trace_parent VARCHAR(55)
   );
   CREATE INDEX idx_outbox_unsent ON outbox_events (id) WHERE sent_at IS NULL AND failed_at IS NULL;
   CREATE INDEX idx_outbox_sent_at ON outbox_events (sent_at) WHERE sent_at IS NOT NULL;
   ```

3. Inject `OutboxPublisher` and call `publish`. Nothing else is needed: the library is a Spring Boot
   auto-configuration (`OutboxAutoConfiguration`). the library adds `com.instaklon.outbox` to Boot's auto-configuration
   packages (like `@AutoConfigurationPackage`, but skipped when the application's own package already covers it, which
   would make Spring Data scan the repository twice), so `OutboxEvent` and `OutboxRepository` are found whatever the application's own base package is,
   without `@EntityScan` or `@EnableJpaRepositories`. Define your own `OutboxPublisher` or `OutboxRelay` bean and the
   library's one backs off.

## Properties

| Property | Default | Meaning |
| --- | --- | --- |
| `app.outbox.poll-interval-ms` | `500` | Pause between delivery rounds |
| `app.outbox.batch-size` | `100` | Rows per round; a full batch continues at once |
| `app.outbox.send-timeout` | `PT10S` | Wait for each Kafka acknowledgement |
| `app.outbox.keep-sent` | `P1D` | How long sent rows are kept before cleanup |
| `app.outbox.cleanup-interval` | `PT1H` | How often cleanup runs |
| `app.outbox.stop-wait` | `PT3S` | How long shutdown waits for a round in progress |

## Shared Kafka wiring and failure policy

The outbox only makes sense if the services on both ends of a topic agree on the wire format and on what happens to a
message nobody can process, so the same jar also carries that (`EventSerializationAutoConfiguration`, registered next
to the outbox in the same `.imports` file). It lives here rather than in `libs/events`, which stays free of Spring
and Kafka (ADR-0006), and rather than in each service, where two copies would drift ([ADR-0007](../../docs/adr/0007-extract-moderation-service.md)).

- **Wire format.** The logical event type name from `EventTypes` goes in the `__TypeId__` header; old class-name
  headers are still read; unregistered names are never instantiated.
- **Unreadable messages.** The value deserializer is wrapped in `ErrorHandlingDeserializer`, so a message that cannot
  be read is reported to the error handler instead of failing every poll forever.
- **Failing messages.** A `DefaultErrorHandler` (`CommonErrorHandler` bean, backs off when the service defines its own)
  retries a failing record with exponential back-off and then publishes it to `<topic>.DLT` (same key, original
  headers plus `kafka_dlt-*` exception headers) and continues with the next record. Unreadable messages are not
  retried; they go to the dead-letter topic at once. Their original bytes are sent as they are by a second producer
  (a copy of the application's own, with a byte-array value serializer).
- Dead-letter topics are not created by the library (it does not know the topics): each service declares
  `<topic>.DLT` as a `NewTopic` for the topics it consumes.

| Property | Default | Meaning |
| --- | --- | --- |
| `app.kafka.error-handler.max-attempts` | `4` | Deliveries of one record before it is dead-lettered (the first included) |
| `app.kafka.error-handler.initial-interval` | `PT1S` | Wait before the first retry |
| `app.kafka.error-handler.multiplier` | `2.0` | Growth of the wait |
| `app.kafka.error-handler.max-interval` | `PT10S` | Upper bound of the wait |

Dead-lettered messages are not replayed automatically; someone has to look at them.

## Tracing

A relay sends a row later and from its own thread, so the trace of the request that wrote the row would be lost at the
outbox. To keep one trace across it, `OutboxPublisher` stores the current trace context in `trace_parent` (a W3C
`traceparent` string, nullable) and `OutboxRelay` makes the Kafka send a child of that stored context; the Kafka
observation then puts the same trace id in the record's `traceparent` header. See
[ADR-0008](../../docs/adr/0008-distributed-tracing.md).

- It is active only when `io.micrometer:micrometer-tracing` is on the classpath and a `Tracer` bean exists (Spring Boot
  provides one with `spring-boot-starter-opentelemetry`); the dependency is optional here. Without it nothing is
  stored and the outbox behaves as before.
- Rows with no stored context (written outside a trace, older rows, the monolith's sweeper) start a new trace when sent.
- A stored value that cannot be read is ignored; it never blocks a send.
- The library does not create the column: add `trace_parent VARCHAR(55)` in your own migration (the entity maps it, and
  `ddl-auto: validate` fails without it). Define an `OutboxTracing` bean to replace the Micrometer-based one.
- For the Kafka record to carry the header, the service enables `spring.kafka.template.observation-enabled`.

## Metrics

Registered when Micrometer is on the classpath:

- `instaklon.outbox.unsent.events` - rows not yet sent (exported as `instaklon_outbox_unsent_events`)
- `instaklon.outbox.oldest.unsent.age` - age in seconds of the oldest unsent row (`instaklon_outbox_oldest_unsent_age_seconds`)

## What it does not do

- It does not make consumers idempotent: delivery is at least once and consumers must tolerate duplicates.
- It does not create or migrate the table, and it does not share one across services.
- It does not guarantee ordering across instances or partitions beyond what Kafka gives per key.
