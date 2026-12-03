package com.instaklon;

import com.instaklon.common.security.JwtKeys;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;

import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The default (no app.auth.jwks-uri): the application reads its own key set over HTTP, on the port it listens on, so a token
 * it signed right after start verifies, and nothing changes for anyone until step 4 points the URI at identity-service.
 */
class JwksOwnKeySetIntegrationTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	JwtKeys ownKeys;

	private int status(String token) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(token);
		return restTemplate.exchange("/api/users/me", HttpMethod.GET, new HttpEntity<>(headers), String.class).getStatusCode().value();
	}

	@Test
	void aTokenTheApplicationSignedVerifiesThroughItsOwnJwks() {
		AuthResponse user = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("jwks_self", "jwks_self@example.com", "password123"), AuthResponse.class).getBody();

		assertThat(status(user.accessToken())).isEqualTo(200);
	}

	@Test
	void aTokenSignedByAnotherKeyIs401() {
		JwtKeys other = JwtKeys.generate("other");
		long now = System.currentTimeMillis();
		String foreign = Jwts.builder().header().keyId(other.kid()).and().issuer("instaklon").subject("1").claim("email", "x@example.com")
				.claim("role", "ADMIN").issuedAt(new Date(now)).expiration(new Date(now + 60_000))
				.signWith(other.signingKey(), Jwts.SIG.RS256).compact();

		assertThat(status(foreign)).isEqualTo(401);
	}

	@Test
	void anExpiredTokenOfTheApplicationsOwnKeyIs401() {
		long now = System.currentTimeMillis();
		String expired = Jwts.builder().header().keyId(ownKeys.kid()).and().issuer("instaklon").subject("1").claim("email", "x@example.com")
				.claim("role", "USER").issuedAt(new Date(now - 600_000)).expiration(new Date(now - 60_000))
				.signWith(ownKeys.signingKey(), Jwts.SIG.RS256).compact();

		assertThat(status(expired)).isEqualTo(401);
	}

}
