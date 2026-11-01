package com.instaklon.common.security;

import io.jsonwebtoken.security.SignatureException;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

	private static final String OLD = "the-old-secret-that-is-long-enough-0123456789";
	private static final String NEW = "the-new-secret-that-is-long-enough-0123456789";
	private static final UserDetails USER = new User("a@example.com", "x", List.of());

	@Test
	void duringARotationATokenSignedUnderTheOldSecretIsStillAccepted() {
		String token = new JwtService(OLD, "", 900_000).generateToken(USER);

		JwtService during = new JwtService(NEW, OLD, 900_000);

		assertThat(during.isTokenValid(token, USER)).isTrue();
		assertThat(new JwtService(NEW, OLD, 900_000).extractEmail(during.generateToken(USER))).isEqualTo("a@example.com");
	}

	@Test
	void newTokensAreSignedUnderTheNewSecretOnly() {
		String token = new JwtService(NEW, OLD, 900_000).generateToken(USER);

		assertThat(new JwtService(NEW, "", 900_000).isTokenValid(token, USER)).isTrue();
		assertThatThrownBy(() -> new JwtService(OLD, "", 900_000).extractEmail(token)).isInstanceOf(SignatureException.class);
	}

	@Test
	void onceTheOldSecretIsDroppedItsTokensAreRefused() {
		String token = new JwtService(OLD, "", 900_000).generateToken(USER);

		assertThatThrownBy(() -> new JwtService(NEW, "", 900_000).extractEmail(token)).isInstanceOf(SignatureException.class);
	}

	@Test
	void anExpiredTokenStaysExpiredUnderThePreviousSecretToo() {
		String token = new JwtService(OLD, "", -1_000).generateToken(USER);

		assertThatThrownBy(() -> new JwtService(NEW, OLD, 900_000).isTokenValid(token, USER))
				.isInstanceOf(io.jsonwebtoken.ExpiredJwtException.class);
	}

}
