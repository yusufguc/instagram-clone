package com.instaklon;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** ADR-0017 step 5, V26: core's users keep only the social profile, and the refresh tokens are gone. */
class AccountsLiveInIdentityMigrationTest extends IntegrationTestBase {

	@Autowired
	JdbcTemplate jdbc;

	@Test
	void usersKeepOnlyIdUsernamePrivacyAndCreatedAt() {
		List<String> columns = jdbc.queryForList(
				"SELECT column_name FROM information_schema.columns WHERE table_schema = current_schema() AND table_name = 'users'", String.class);

		assertThat(columns).containsExactlyInAnyOrder("id", "username", "is_private", "created_at");
	}

	@Test
	void theRefreshTokensTableIsGone() {
		assertThat(jdbc.queryForObject("SELECT to_regclass('refresh_tokens')::text", String.class)).isNull();
	}

	@Test
	void noIndexOrCheckOfTheDroppedColumnsIsLeftBehind() {
		assertThat(jdbc.queryForList("SELECT indexname FROM pg_indexes WHERE tablename = 'users' ORDER BY 1", String.class))
				.noneMatch(name -> name.contains("email") || name.contains("role"));
		assertThat(jdbc.queryForList("SELECT conname FROM pg_constraint WHERE conrelid = 'users'::regclass AND contype = 'c'", String.class))
				.isEmpty();
	}

	@Test
	void aUserRowStillTakesIdAndUsernameWithPrivacyAndDateFilledIn() {
		Long id = jdbc.queryForObject("SELECT nextval(pg_get_serial_sequence('users', 'id'))", Long.class);

		jdbc.update("INSERT INTO users (id, username, created_at) VALUES (?, ?, now())", id, "v26_" + id);

		assertThat(jdbc.queryForObject("SELECT is_private FROM users WHERE id = ?", Boolean.class, id)).isFalse();
	}

}
