package com.instaklon;

import com.instaklon.support.TestIdentity;
import com.instaklon.support.TestSigningKey;
import com.instaklon.user.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ADR-0017: core verifies access tokens through the JWKS URI, over HTTP, like the other services; it has no key of its own.
 * Here the URI is the test identity's key set (src/test only): its key is accepted, anything else is not.
 */
class JwksVerificationIntegrationTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	private int status(String token) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(token);
		return restTemplate.exchange("/api/follow-requests/count", HttpMethod.GET, new HttpEntity<>(headers), String.class)
				.getStatusCode().value();
	}

	@Test
	void aTokenSignedByTheKeyInTheConfiguredJwksIsAccepted() {
		assertThat(status(TestIdentity.KEY.accessToken(31337L, "x@example.com", Role.USER))).isEqualTo(200);
	}

	@Test
	void aTokenSignedByAKeyThatIsNotInTheJwksIs401() {
		assertThat(status(TestSigningKey.generate(TestIdentity.KEY.kid()).accessToken(31337L, "x@example.com", Role.USER)))
				.as("same kid, other key").isEqualTo(401);
		assertThat(status(TestSigningKey.generate("unknown").accessToken(31337L, "x@example.com", Role.USER))).as("unknown kid").isEqualTo(401);
	}

	@Test
	void anExpiredTokenIs401() {
		assertThat(status(TestIdentity.KEY.expiredToken(31337L, "x@example.com", Role.USER))).isEqualTo(401);
	}

	@Test
	void noTokenAndGarbageAre401() {
		assertThat(restTemplate.getForEntity("/api/follow-requests/count", String.class).getStatusCode().value()).isEqualTo(401);
		assertThat(status("not-a-token")).isEqualTo(401);
	}

}
