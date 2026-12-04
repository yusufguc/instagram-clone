package com.instaklon.support;

import com.instaklon.events.user.UserEvent;
import com.instaklon.user.Role;
import com.instaklon.user.UserEventConsumer;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Makes accounts the way the application now learns them (ADR-0017 step 5). Credentials live in identity-service, so there
 * is nothing to register against: the user row is written by {@link UserEventConsumer} exactly as for a message of the
 * {@code user-events} topic, and the caller gets an access token signed by the test identity key ({@link TestIdentity}) with
 * the claims identity would issue. Nothing here exists in src/main.
 */
public class TestAccounts {

	/** What registering used to return, plus what the token says. */
	public record Account(Long userId, String username, String email, Role role, String accessToken) {
	}

	private final UserEventConsumer consumer;
	private final JdbcTemplate jdbc;

	public TestAccounts(UserEventConsumer consumer, JdbcTemplate jdbc) {
		this.consumer = consumer;
		this.jdbc = jdbc;
	}

	public Account register(String username, String email) {
		return register(username, email, Role.USER);
	}

	public Account register(String username) {
		return register(username, username + "@example.com");
	}

	public Account register(String username, String email, Role role) {
		// An id from the users sequence, so it cannot collide with a row a test writes without an id.
		Long id = jdbc.queryForObject("SELECT nextval(pg_get_serial_sequence('users', 'id'))", Long.class);
		consumer.onUserEvent(new UserEvent(id, username));
		return new Account(id, username, email, role, tokenFor(id, email, role));
	}

	/** A fresh valid token of the test identity key for an account (another role, say: the next token says ADMIN). */
	public String tokenFor(Long userId, String email, Role role) {
		return TestIdentity.KEY.accessToken(userId, email, role);
	}

}
