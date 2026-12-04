package com.instaklon;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.instaklon.events.Topics;
import com.instaklon.events.user.UserEvent;
import com.instaklon.support.TestAccounts.Account;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.common.config.ConfigResource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** user-events (ADR-0013): the topic is compacted, and a seed writes a message for the users that exist (the events themselves are identity-service's since ADR-0017). */
class UserEventsIntegrationTest extends IntegrationTestBase {

	private static final ObjectMapper JSON = new ObjectMapper();

	@Autowired
	JdbcTemplate jdbc;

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
		Account first = accounts.register("seed_u1");
		Account second = accounts.register("seed_u2");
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
