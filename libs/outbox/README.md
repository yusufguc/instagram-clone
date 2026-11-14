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
       failure VARCHAR(500)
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

## Metrics

Registered when Micrometer is on the classpath:

- `instaklon.outbox.unsent.events` - rows not yet sent (exported as `instaklon_outbox_unsent_events`)
- `instaklon.outbox.oldest.unsent.age` - age in seconds of the oldest unsent row (`instaklon_outbox_oldest_unsent_age_seconds`)

## What it does not do

- It does not handle consumer-side errors, retries or dead-lettering: that is the consumer's job, and consumers must
  tolerate duplicates.
- It does not create or migrate the table, and it does not share one across services.
- It does not guarantee ordering across instances or partitions beyond what Kafka gives per key.
