package com.instaklon.identity;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The service starts against a real Postgres and Flyway builds the schema (the copy of step 4 inserts explicit ids). */
// No Kafka runs here (nothing is registered, so nothing is sent): the admin client gives up quickly instead of for 40 s.
@SpringBootTest(properties = { "management.tracing.export.otlp.enabled=false", "management.server.port=0",
		"spring.kafka.admin.properties.default.api.timeout.ms=1000", "spring.kafka.admin.properties.request.timeout.ms=1000" })
class IdentityServiceTest {

	@ServiceConnection
	static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

	static {
		postgres.start();
	}

	@Autowired
	JdbcTemplate jdbc;

	@Test
	void flywayCreatesTheIdentityTablesWithoutPrivacy() {
		List<String> users = columns("users");
		assertThat(users).containsExactlyInAnyOrder("id", "username", "email", "password_hash", "role", "created_at");
		assertThat(columns("refresh_tokens")).containsExactlyInAnyOrder("id", "user_id", "nonce", "expires_at", "revoked",
				"created_at", "rotated_at", "replaced_by_id");
	}

	@Test
	void idsCanBeCopiedInAndTheSequenceMovedPastThem() {
		jdbc.update("INSERT INTO users (id, username, email, password_hash) VALUES (500, 'copied', 'copied@example.com', 'x')");
		jdbc.execute("SELECT setval(pg_get_serial_sequence('users', 'id'), (SELECT max(id) FROM users))");
		Long next = jdbc.queryForObject(
				"INSERT INTO users (username, email, password_hash) VALUES ('later', 'later@example.com', 'x') RETURNING id",
				Long.class);
		assertThat(next).isEqualTo(501L);
	}

	private List<String> columns(String table) {
		return jdbc.queryForList(
				"SELECT column_name FROM information_schema.columns WHERE table_schema = 'public' AND table_name = ?",
				String.class, table);
	}

}
