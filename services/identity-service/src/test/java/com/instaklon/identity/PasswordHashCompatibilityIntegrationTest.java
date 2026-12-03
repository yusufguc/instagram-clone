package com.instaklon.identity;

import com.instaklon.identity.auth.dto.LoginRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Step 4 copies the monolith's password hashes into this database as they are, so a hash made by the monolith's encoder
 * (a plain {@code new BCryptPasswordEncoder()}, strength 10) must verify here, and the hashes made here must be of the same kind.
 */
class PasswordHashCompatibilityIntegrationTest extends IdentityIntegrationTestBase {

	// Made outside this code base (Apache htpasswd, bcrypt, cost 10, the $2y$ prefix) for the password below.
	private static final String HASH_FROM_ANOTHER_BCRYPT = "$2y$10$GQvLw0p26ZvxijOUmS0gWOC7njBSuktmaiy6BscKoiDY61mHzvTpy";

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	PasswordEncoder encoder;

	private void copyUser(String name, String hash) {
		jdbc.update("INSERT INTO users (username, email, password_hash, role) VALUES (?, ?, ?, 'USER')", name, name + "@example.com", hash);
	}

	private HttpStatus login(String name, String password) {
		return (HttpStatus) restTemplate.postForEntity("/api/auth/login", new LoginRequest(name + "@example.com", password), String.class)
				.getStatusCode();
	}

	@Test
	void aHashMadeByTheMonolithsEncoderVerifiesInLogin() {
		copyUser("hash_monolith", new BCryptPasswordEncoder().encode("monolith-password-1"));

		assertThat(login("hash_monolith", "monolith-password-1")).isEqualTo(HttpStatus.OK);
		assertThat(login("hash_monolith", "monolith-password-2")).isEqualTo(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void aHashFromAnotherBcryptImplementationVerifiesToo() {
		copyUser("hash_foreign", HASH_FROM_ANOTHER_BCRYPT);

		assertThat(login("hash_foreign", "monolith-password-1")).isEqualTo(HttpStatus.OK);
	}

	@Test
	void identitysEncoderIsStrengthTenLikeTheMonolithsAndItsHashesVerifyWithTheMonolithsEncoder() {
		String hash = encoder.encode("some-password-123");

		assertThat(hash).startsWith("$2a$10$");
		assertThat(new BCryptPasswordEncoder().matches("some-password-123", hash)).isTrue();
		assertThat(encoder.matches("some-password-123", new BCryptPasswordEncoder().encode("some-password-123"))).isTrue();
	}

}
