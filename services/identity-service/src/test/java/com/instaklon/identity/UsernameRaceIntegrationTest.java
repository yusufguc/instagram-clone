package com.instaklon.identity;

import com.instaklon.identity.auth.dto.RegisterRequest;
import com.instaklon.identity.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;

/**
 * The race behind the username check, made certain: the check says "free" although the name is taken (as when another
 * registration commits between the check and the insert), so only the unique constraint can refuse it. That must be the
 * same 409 as the check's, not a 500, and leave no user and no user-events row behind.
 */
class UsernameRaceIntegrationTest extends IdentityIntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	JdbcTemplate jdbc;

	@MockitoSpyBean
	UserRepository users;

	@Test
	void theUniqueConstraintAloneRefusesATakenUsernameWith409AndLeavesNothingBehind() {
		restTemplate.postForEntity("/api/auth/register", new RegisterRequest("raced", "raced1@example.com", "password123"), String.class);
		doReturn(false).when(users).existsByUsername(anyString());

		ResponseEntity<String> second = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("raced", "raced2@example.com", "password123"), String.class);

		assertThat(second.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
		assertThat(second.getBody()).isEqualTo("{\"error\":\"username already taken: raced\"}");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email = 'raced2@example.com'", Long.class)).isZero();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE topic = 'user-events' AND payload LIKE '%raced%'", Long.class))
				.as("only the first registration's event").isEqualTo(1);
	}

	@Test
	void theUniqueConstraintAloneRefusesATakenEmailWith409Too() {
		restTemplate.postForEntity("/api/auth/register", new RegisterRequest("raced_e1", "raced_e@example.com", "password123"), String.class);
		doReturn(false).when(users).existsByEmail(anyString());

		ResponseEntity<String> second = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("raced_e2", "raced_e@example.com", "password123"), String.class);

		assertThat(second.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
		assertThat(second.getBody()).isEqualTo("{\"error\":\"email already registered: raced_e@example.com\"}");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE username = 'raced_e2'", Long.class)).isZero();
	}

}
