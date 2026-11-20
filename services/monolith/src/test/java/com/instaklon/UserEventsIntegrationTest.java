package com.instaklon;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.instaklon.events.Topics;
import com.instaklon.events.user.UserEvent;
import com.instaklon.outbox.OutboxEvent;
import com.instaklon.outbox.OutboxRepository;
import com.instaklon.user.AuthService;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.common.config.ConfigResource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** user-events (ADR-0013): one message per user created, in the registration's transaction, and a seed for the users that exist. */
class UserEventsIntegrationTest extends IntegrationTestBase {

	private static final ObjectMapper JSON = new ObjectMapper();

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	OutboxRepository outboxRepository;

	@Autowired
	AuthService authService;

	@Autowired
	TransactionTemplate transactionTemplate;

	@Autowired
	JdbcTemplate jdbc;

	private List<OutboxEvent> userRows(String key) {
		return outboxRepository.findAll().stream()
				.filter(e -> e.getTopic().equals(Topics.USER_EVENTS) && e.getEventKey().equals(key)).toList();
	}

	@Test
	void registrationWritesOneUserEventKeyedByTheUserId() throws Exception {
		AuthResponse user = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("ue_ayse", "ue_ayse@example.com", "password123"), AuthResponse.class).getBody();

		List<OutboxEvent> rows = userRows(user.userId().toString());

		assertThat(rows).hasSize(1);
		assertThat(rows.get(0).getPayloadType()).isEqualTo("user");
		assertThat(JSON.readValue(rows.get(0).getPayload(), UserEvent.class)).isEqualTo(new UserEvent(user.userId(), "ue_ayse"));
	}

	@Test
	void aRolledBackRegistrationLeavesNoUserEvent() {
		assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status -> {
			authService.register(new RegisterRequest("ue_ghost", "ue_ghost@example.com", "password123"));
			throw new IllegalStateException("something later in the same transaction failed");
		})).isInstanceOf(IllegalStateException.class);

		assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE username = 'ue_ghost'", Long.class)).isZero();
		assertThat(outboxRepository.findAll()).noneMatch(e -> e.getTopic().equals(Topics.USER_EVENTS) && e.getPayload().contains("ue_ghost"));
	}

	@Test
	void theTopicIsCompacted() throws Exception {
		try (Admin admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers()))) {
			var config = admin.describeConfigs(List.of(new ConfigResource(ConfigResource.Type.TOPIC, Topics.USER_EVENTS)))
					.all().get().values().iterator().next();

			assertThat(config.get("cleanup.policy").value()).isEqualTo("compact");
		}
	}

	@Test
	void theSeedWritesOneEventPerExistingUser() throws Exception {
		AuthResponse first = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("seed_u1", "seed_u1@example.com", "password123"), AuthResponse.class).getBody();
		AuthResponse second = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("seed_u2", "seed_u2@example.com", "password123"), AuthResponse.class).getBody();
		jdbc.update("DELETE FROM outbox_events WHERE topic = ?", Topics.USER_EVENTS);

		jdbc.execute(new String(new ClassPathResource("db/migration/V21__seed_user_events.sql").getInputStream().readAllBytes(),
				StandardCharsets.UTF_8));

		List<Map<String, Object>> rows = jdbc.queryForList(
				"SELECT event_key, payload_type, payload FROM outbox_events WHERE topic = ?", Topics.USER_EVENTS);
		assertThat(rows).hasSize(jdbc.queryForObject("SELECT count(*) FROM users", Integer.class));
		assertThat(rows).extracting(row -> row.get("payload_type")).containsOnly("user");
		assertThat(rows).extracting(row -> row.get("event_key")).doesNotHaveDuplicates()
				.contains(first.userId().toString(), second.userId().toString());
		UserEvent event = JSON.readValue((String) rows.stream().filter(row -> row.get("event_key").equals(second.userId().toString()))
				.findFirst().orElseThrow().get("payload"), UserEvent.class);
		assertThat(event).isEqualTo(new UserEvent(second.userId(), "seed_u2"));
	}

}
