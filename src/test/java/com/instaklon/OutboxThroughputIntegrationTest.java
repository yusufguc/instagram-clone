package com.instaklon;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Every like and comment writes an event that the relay must carry to Kafka, so under load the relay has to keep
 * up with the rate at which events are written, or notifications arrive later and later. Sending one event at a
 * time and waiting for its acknowledgement caps it at roughly a hundred events a second; this checks that a backlog
 * of thousands clears quickly, and that it still reaches Kafka in the order it was written.
 */
class OutboxThroughputIntegrationTest extends IntegrationTestBase {

	private static final String TOPIC = "outbox-throughput";
	private static final int EVENTS = 3000;

	@Autowired
	JdbcTemplate jdbc;

	@Test
	void aBacklogOfThousandsOfEventsClearsQuicklyAndKeepsItsOrder() {
		String run = UUID.randomUUID().toString().substring(0, 8);
		List<Object[]> rows = new ArrayList<>();
		for (int i = 0; i < EVENTS; i++) {
			rows.add(new Object[] { TOPIC, run + "-" + String.format("%05d", i), "com.instaklon.notification.event.NotificationEvent",
					"{\"type\":\"LIKE\",\"recipientUserId\":1,\"actorUserId\":2,\"postId\":null,\"eventId\":\"" + UUID.randomUUID() + "\"}" });
		}

		long started = System.nanoTime();
		jdbc.batchUpdate("insert into outbox_events (topic, event_key, payload_type, payload) values (?, ?, ?, ?)", rows);
		await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(100)).until(() ->
				jdbc.queryForObject("select count(*) from outbox_events where topic = ? and sent_at is null and failed_at is null",
						Integer.class, TOPIC) == 0);
		double seconds = (System.nanoTime() - started) / 1e9;

		assertThat(EVENTS / seconds).as("events per second while draining %d events (took %.1f s)", EVENTS, seconds)
				.isGreaterThan(250.0);
		assertThat(keysInKafka(run)).as("the order they were written in")
				.containsExactlyElementsOf(rows.stream().map(r -> (String) r[1]).toList());
	}

	private List<String> keysInKafka(String run) {
		Properties props = new Properties();
		props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
		props.put(ConsumerConfig.GROUP_ID_CONFIG, "throughput-test-" + UUID.randomUUID());
		props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
		props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
		props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
		List<String> keys = new ArrayList<>();
		try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
			consumer.subscribe(List.of(TOPIC));
			long deadline = System.currentTimeMillis() + 30_000;
			while (keys.size() < EVENTS && System.currentTimeMillis() < deadline) {
				for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
					if (record.key().startsWith(run)) {
						keys.add(record.key());
					}
				}
			}
		}
		return keys;
	}

}
