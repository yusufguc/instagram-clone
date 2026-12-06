package com.instaklon.gateway;

import com.nimbusds.jose.jwk.RSAKey;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** What the gateway does when identity-service's key endpoint is down or its key set changes without a new token. */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class JwksOutageTest extends GatewayTestBase {

	static final RSAKey OWN_KEY = Tokens.newKey();
	static final JwksStub OWN_JWKS = new JwksStub(OWN_KEY);

	@DynamicPropertySource
	static void ownKeys(DynamicPropertyRegistry registry) {
		registry.add("GATEWAY_JWKS_URI", OWN_JWKS::uri);
		sharedRedis(registry);
		registry.add("gateway.auth.jwks-min-refetch-interval", () -> "PT0.2S");
		registry.add("gateway.auth.jwks-cache-ttl", () -> "PT1S");
	}

	private int status(String token) {
		return client.get().uri("/api/feed").header(HttpHeaders.AUTHORIZATION, bearer(token)).exchange()
				.returnResult(Void.class).getStatus().value();
	}

	@Test
	void withNoKeysAtAllAndTheCoreServiceDownATokenCannotBeCheckedWhichIs503NotASignedOutUser() {
		OWN_JWKS.failing(true);
		try {
			assertThat(status(Tokens.valid(OWN_KEY, "1"))).isEqualTo(503);
			client.get().uri("/api/feed").header(HttpHeaders.AUTHORIZATION, bearer(Tokens.valid(OWN_KEY, "1"))).exchange()
					.expectBody().json("{\"error\":\"service unavailable, try again later\"}", true);
			assertThat(UPSTREAM.seen()).isEmpty();
		}
		finally {
			OWN_JWKS.failing(false);
		}
	}

	@Test
	void keysAlreadyFetchedKeepWorkingWhileTheCoreServiceIsDownEvenPastTheirExpiry() throws InterruptedException {
		assertThat(status(Tokens.valid(OWN_KEY, "1"))).isEqualTo(200);
		OWN_JWKS.failing(true);
		try {
			Thread.sleep(1_200); // past the 1 s expiry
			assertThat(status(Tokens.valid(OWN_KEY, "1"))).isEqualTo(200);
			assertThat(status(Tokens.valid(Tokens.newKey(), "1"))).as("a key id nobody has, and nothing to check it against").isEqualTo(503);
		}
		finally {
			OWN_JWKS.failing(false);
		}
	}

	@Test
	void aKeyTheCoreServiceDroppedStopsBeingTrustedOnceTheCachedSetExpires() throws InterruptedException {
		assertThat(status(Tokens.valid(OWN_KEY, "1"))).isEqualTo(200);
		RSAKey replacement = Tokens.newKey();
		OWN_JWKS.publish(replacement);
		try {
			assertThat(status(Tokens.valid(OWN_KEY, "1"))).as("still cached").isEqualTo(200);
			Thread.sleep(1_200);
			assertThat(status(Tokens.valid(OWN_KEY, "1"))).as("expired set is fetched again").isEqualTo(401);
		}
		finally {
			OWN_JWKS.publish(OWN_KEY);
		}
	}

}
