package com.instaklon.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class JwksFloodTest extends GatewayTestBase {

	static final JwksStub OWN_JWKS = new JwksStub(KEY);

	@DynamicPropertySource
	static void ownKeys(DynamicPropertyRegistry registry) {
		registry.add("GATEWAY_JWKS_URI", OWN_JWKS::uri);
		sharedRedis(registry);
		registry.add("gateway.auth.jwks-min-refetch-interval", () -> "PT1H");
	}

	private int status(String token) {
		return client.get().uri("/api/feed").header(HttpHeaders.AUTHORIZATION, bearer(token)).exchange()
				.returnResult(Void.class).getStatus().value();
	}

	@Test
	void aFloodOfTokensWithKeyIdsNobodyPublishedCannotMakeTheGatewayHammerTheCoreService() {
		assertThat(status(Tokens.valid(KEY, "1"))).isEqualTo(200);
		int before = OWN_JWKS.fetches();

		IntStream.range(0, 200).forEach(i -> assertThat(status(Tokens.valid(Tokens.newKeyFast(), "1"))).isEqualTo(401));

		assertThat(OWN_JWKS.fetches() - before).as("fetches caused by 200 unknown key ids").isZero();
	}

}
