package com.instaklon;

import com.instaklon.events.Topics;
import com.instaklon.events.user.UserEvent;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Core learns its users from user-events (ADR-0017 step 3): an upsert by id that only ever writes the username of a row
 * that exists, so repeating a message, or reading the monolith's own registrations, changes nothing.
 */
class UserEventConsumerIntegrationTest extends IntegrationTestBase {

	private static final String GROUP = "instaklon-core-users";

	@Autowired
	KafkaTemplate<String, Object> kafkaTemplate;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	TestRestTemplate restTemplate;

	/** An id no registration of this test run will ever be given (the sequence starts at 1). */
	private static long freshId() {
		return 5_000_000_000L + ThreadLocalRandom.current().nextLong(1_000_000_000L);
	}

	private void send(long id, String username) throws Exception {
		kafkaTemplate.send(Topics.USER_EVENTS, String.valueOf(id), new UserEvent(id, username)).get();
	}

	/** The group has committed everything that was sent: whatever the consumer did with it, it is done. */
	private void awaitConsumerCaughtUp() {
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
			try (Admin admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers()))) {
				TopicPartition partition = new TopicPartition(Topics.USER_EVENTS, 0);
				long end = admin.listOffsets(Map.of(partition, OffsetSpec.latest())).all().get().get(partition).offset();
				OffsetAndMetadata committed = admin.listConsumerGroupOffsets(GROUP).partitionsToOffsetAndMetadata().get().get(partition);
				assertThat(committed).isNotNull();
				assertThat(committed.offset()).isEqualTo(end);
			}
		});
	}

	private Map<String, Object> row(long id) {
		List<Map<String, Object>> rows = jdbc.queryForList(
				"SELECT id, username, email, password_hash, is_private, role, created_at, xmin::text AS version FROM users WHERE id = ?", id);
		return rows.isEmpty() ? null : rows.get(0);
	}

	@Test
	void aNewUserEventCreatesAPublicUserWithoutCredentials() throws Exception {
		long id = freshId();

		send(id, "uec_new_" + id);

		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(row(id)).isNotNull());
		Map<String, Object> row = row(id);
		assertThat(row.get("username")).isEqualTo("uec_new_" + id);
		assertThat(row.get("email")).isNull();
		assertThat(row.get("password_hash")).isNull();
		assertThat(row.get("is_private")).isEqualTo(false);
		assertThat(row.get("role")).isEqualTo("USER");
		assertThat(row.get("created_at")).isNotNull();
	}

	@Test
	void aRenamedUserChangesOnlyTheUsername() throws Exception {
		long id = freshId();
		send(id, "uec_before_" + id);
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(row(id)).isNotNull());
		jdbc.update("UPDATE users SET email = ?, password_hash = 'hash', is_private = true, role = 'ADMIN' WHERE id = ?",
				"uec_" + id + "@example.com", id);
		Object createdAt = row(id).get("created_at");

		send(id, "uec_after_" + id);

		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(row(id).get("username")).isEqualTo("uec_after_" + id));
		Map<String, Object> row = row(id);
		assertThat(row.get("email")).isEqualTo("uec_" + id + "@example.com");
		assertThat(row.get("password_hash")).isEqualTo("hash");
		assertThat(row.get("is_private")).isEqualTo(true);
		assertThat(row.get("role")).isEqualTo("ADMIN");
		assertThat(row.get("created_at")).isEqualTo(createdAt);
	}

	@Test
	void theSameEventTwiceIsANoOp() throws Exception {
		long id = freshId();
		send(id, "uec_twice_" + id);
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(row(id)).isNotNull());
		awaitConsumerCaughtUp();
		Map<String, Object> before = row(id);

		send(id, "uec_twice_" + id);
		awaitConsumerCaughtUp();

		assertThat(row(id)).as("same row version: not even rewritten").isEqualTo(before);
	}

	@Test
	void theMonolithsOwnRegistrationComingBackAsAnEventChangesNothing() {
		AuthResponse user = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("uec_own", "uec_own@example.com", "password123"), AuthResponse.class).getBody();
		Map<String, Object> before = row(user.userId());

		// The outbox relay sends the registration's event; wait until the consumer has read everything sent so far.
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(jdbc.queryForObject(
				"SELECT count(*) FROM outbox_events WHERE topic = ? AND event_key = ? AND sent_at IS NOT NULL", Long.class,
				Topics.USER_EVENTS, user.userId().toString())).isEqualTo(1L));
		awaitConsumerCaughtUp();

		assertThat(row(user.userId())).isEqualTo(before);
		assertThat(before.get("email")).isEqualTo("uec_own@example.com");
		assertThat(before.get("password_hash")).isNotNull();
	}

}
