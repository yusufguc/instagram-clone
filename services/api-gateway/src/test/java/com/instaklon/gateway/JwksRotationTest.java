package com.instaklon.gateway;

import com.nimbusds.jose.jwk.RSAKey;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A development identity-service makes a new key at every start (ADR-0010) while the gateway keeps the key set it fetched. Its
 * own stub, so rotating keys here cannot disturb the other tests.
 */
class JwksRotationTest extends GatewayTestBase {

	static final JwksStub OWN_JWKS = new JwksStub(KEY);

	@DynamicPropertySource
	static void ownKeys(DynamicPropertyRegistry registry) {
		registry.add("GATEWAY_JWKS_URI", OWN_JWKS::uri);
		sharedRedis(registry);
		registry.add("gateway.auth.jwks-min-refetch-interval", () -> "PT1S");
	}

	private int status(String token) {
		return client.get().uri("/api/feed").header(HttpHeaders.AUTHORIZATION, bearer(token)).exchange()
				.returnResult(Void.class).getStatus().value();
	}

	@Test
	void aTokenSignedByANewKeyIsAcceptedAfterTheCoreServiceRestartedWithoutRestartingTheGateway() throws InterruptedException {
		assertThat(status(Tokens.valid(KEY, "1"))).isEqualTo(200);

		RSAKey restarted = Tokens.newKey();
		OWN_JWKS.publish(restarted);
		Thread.sleep(1_100); // the refetch cooldown since the last fetch

		assertThat(status(Tokens.valid(restarted, "1"))).as("a new kid makes the gateway fetch the key set again").isEqualTo(200);
		assertThat(status(Tokens.valid(KEY, "1"))).as("the old key is gone from the set").isEqualTo(401);
	}

}
