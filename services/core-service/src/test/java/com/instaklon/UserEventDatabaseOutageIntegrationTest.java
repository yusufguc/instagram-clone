package com.instaklon;

import com.instaklon.events.Topics;
import com.instaklon.events.user.UserEvent;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

/**
 * A user who registers while core's database is briefly unreachable must still reach core: the consumer retries a
 * failure caused by the database instead of dead-lettering the record (libs/outbox), so the row exists once the
 * database is back and nothing lands on user-events.DLT.
 */
class UserEventDatabaseOutageIntegrationTest extends IntegrationTestBase {

	@Autowired
	KafkaTemplate<String, Object> kafkaTemplate;

	@MockitoSpyBean
	JdbcTemplate jdbc;

	@Test
	void aUserEventSurvivesTheDatabaseBeingUnreachableForLongerThanTheBoundedRetries() throws Exception {
		long id = 6_000_000_000L + ThreadLocalRandom.current().nextLong(1_000_000_000L);
		// As many failures as max-attempts (4): a bounded policy would have dead-lettered the record by now.
		AtomicInteger failures = new AtomicInteger();
		doAnswer((InvocationOnMock call) -> {
			Object[] args = call.getArguments();
			// getArguments() has the varargs spread out: the SQL, then the id, then the username
			boolean ours = args.length > 1 && Long.valueOf(id).equals(args[1]);
			if (ours && failures.incrementAndGet() <= 4) {
				throw new CannotGetJdbcConnectionException("database unreachable (simulated)");
			}
			return call.callRealMethod();
		}).when(jdbc).update(anyString(), any(Object[].class));

		kafkaTemplate.send(Topics.USER_EVENTS, String.valueOf(id), new UserEvent(id, "outage_" + id)).get();

		await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> assertThat(
				jdbc.queryForList("SELECT username FROM users WHERE id = ?", String.class, id)).containsExactly("outage_" + id));
		assertThat(failures.get()).as("it really failed first").isGreaterThan(3);
		assertThat(deadLettered(String.valueOf(id))).as("nothing on user-events.DLT").isFalse();
	}

	private boolean deadLettered(String key) {
		Properties props = new Properties();
		props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
		props.put(ConsumerConfig.GROUP_ID_CONFIG, "outage-dlt-check-" + System.nanoTime());
		props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
		props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class);
		try (KafkaConsumer<String, byte[]> consumer = new KafkaConsumer<>(props)) {
			consumer.subscribe(List.of(Topics.USER_EVENTS + ".DLT"));
			long until = System.currentTimeMillis() + 3_000;
			while (System.currentTimeMillis() < until) {
				for (ConsumerRecord<String, byte[]> record : consumer.poll(Duration.ofMillis(500))) {
					if (key.equals(record.key())) {
						return true;
					}
				}
			}
		}
		return false;
	}

}
