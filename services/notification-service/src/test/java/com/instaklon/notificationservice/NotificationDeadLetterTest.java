package com.instaklon.notificationservice;

import com.instaklon.events.Topics;
import com.instaklon.events.notification.NotificationEvent;
import com.instaklon.events.notification.NotificationType;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The failure policy of libs/outbox on the notifications topic: a message nobody can read goes to notifications.DLT and
 * must not stop the ones behind it. (Until ADR-0013 step 4 this was checked on the monolith's own consumer of the topic.)
 */
class NotificationDeadLetterTest extends ServiceTestBase {

	@Autowired
	KafkaTemplate<String, Object> kafkaTemplate;

	@Autowired
	JdbcTemplate jdbc;

	@Test
	void anUnreadableMessageGoesToTheDeadLetterTopicAndTheNextOneIsStillStored() throws Exception {
		byte[] garbage = "this is {not json".getBytes(StandardCharsets.UTF_8);
		String key = "dlt-" + UUID.randomUUID();
		long recipient = 650_001;

		Properties producerProps = new Properties();
		producerProps.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
		producerProps.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
		producerProps.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class);
		try (KafkaProducer<String, byte[]> producer = new KafkaProducer<>(producerProps)) {
			ProducerRecord<String, byte[]> bad = new ProducerRecord<>(Topics.NOTIFICATIONS, key, garbage);
			bad.headers().add("__TypeId__", "notification".getBytes(StandardCharsets.UTF_8));
			producer.send(bad).get();
		}
		NotificationEvent event = new NotificationEvent(NotificationType.FOLLOW, recipient, 5L, null);
		kafkaTemplate.send(Topics.NOTIFICATIONS, key, event).get();

		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(jdbc.queryForObject(
				"SELECT count(*) FROM notifications WHERE event_id = ?", Long.class, event.eventId())).isEqualTo(1));

		Properties consumerProps = new Properties();
		consumerProps.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
		consumerProps.put(ConsumerConfig.GROUP_ID_CONFIG, "dlt-check-" + System.nanoTime());
		consumerProps.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
		consumerProps.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		consumerProps.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class);
		ConsumerRecord<String, byte[]> dead = null;
		try (KafkaConsumer<String, byte[]> consumer = new KafkaConsumer<>(consumerProps)) {
			consumer.subscribe(List.of(Topics.NOTIFICATIONS + ".DLT"));
			long until = System.currentTimeMillis() + 20_000;
			while (dead == null && System.currentTimeMillis() < until) {
				for (ConsumerRecord<String, byte[]> record : consumer.poll(Duration.ofMillis(500))) {
					if (key.equals(record.key())) {
						dead = record;
					}
				}
			}
		}
		assertThat(dead).as("record on notifications.DLT").isNotNull();
		assertThat(dead.value()).isEqualTo(garbage);
		assertThat(dead.headers().lastHeader("kafka_dlt-original-topic")).isNotNull();
		assertThat(dead.headers().lastHeader("kafka_dlt-exception-fqcn")).isNotNull();
	}

}
