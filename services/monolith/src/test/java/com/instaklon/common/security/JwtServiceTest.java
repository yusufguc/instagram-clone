package com.instaklon.common.security;

import com.instaklon.user.Role;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

/** Signing only; what a verifier makes of these tokens is in AccessTokenVerifierTest (ADR-0017 step 3). */
class JwtServiceTest {

	private static final long FIFTEEN_MINUTES = 900_000;
	private static final UserPrincipal USER = new UserPrincipal(42L, "a@example.com", Role.USER);

	private static JwtService service(JwtKeys keys) {
		return new JwtService(keys, FIFTEEN_MINUTES);
	}

	@Test
	void aTokenSignedByOurKeyValidatesAndCarriesIdEmailAndRole() {
		JwtKeys keys = JwtKeys.generate("k1");

		TokenClaims claims = TestVerifiers.over(keys).verify(service(keys).generateToken(USER));

		assertThat(claims.userId()).isEqualTo(42L);
		assertThat(claims.email()).isEqualTo("a@example.com");
		assertThat(claims.role()).isEqualTo(Role.USER);
	}

	@Test
	void theHeaderNamesTheAlgorithmAndTheKey() {
		String token = service(JwtKeys.generate("k1")).generateToken(USER);

		String header = new String(Base64.getUrlDecoder().decode(token.split("\\.")[0]), StandardCharsets.UTF_8);

		assertThat(header).contains("\"alg\":\"RS256\"").contains("\"kid\":\"k1\"");
	}

	@Test
	void theClaimsAreIdAsSubjectEmailRoleAndIssuer() {
		String token = service(JwtKeys.generate("k1")).generateToken(new UserPrincipal(7L, "b@example.com", Role.ADMIN));

		String payload = new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8);

		assertThat(payload).contains("\"sub\":\"7\"").contains("\"email\":\"b@example.com\"").contains("\"role\":\"ADMIN\"")
				.contains("\"iss\":\"instaklon\"").contains("\"iat\":").contains("\"exp\":");
	}

	@Test
	void newTokensAreSignedByTheCurrentKeyOnly() {
		JwtKeys oldKeys = JwtKeys.generate("old");
		JwtKeys rotated = JwtKeys.generate("new", java.util.List.of(oldKeys.publicKey()));
		String token = service(rotated).generateToken(USER);

		assertThat(token.split("\\.")[0]).isNotEmpty();
		assertThat(new String(Base64.getUrlDecoder().decode(token.split("\\.")[0]), StandardCharsets.UTF_8)).contains("\"kid\":\"new\"");
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> TestVerifiers.over(oldKeys).verify(token))
				.isInstanceOf(org.springframework.security.oauth2.jwt.BadJwtException.class);
	}

}
