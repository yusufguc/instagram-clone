package com.instaklon.notificationservice;

import com.nimbusds.jose.jwk.RSAKey;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * A development identity-service makes a new key at every start (ADR-0010) while this service keeps the key set it fetched, and a
 * stream of made-up key ids must not turn every request into a request to core-service. Own stub, so rotating keys here
 * cannot disturb other tests.
 */
@AutoConfigureMockMvc
class JwksRotationTest extends ServiceTestBase {

	static final JwksStub OWN_JWKS = new JwksStub(KEY);

	@DynamicPropertySource
	static void ownKeys(DynamicPropertyRegistry registry) {
		registry.add("notification.auth.jwks-uri", OWN_JWKS::uri);
		registry.add("notification.auth.jwks-min-refetch-interval", () -> "PT1S");
	}

	@Autowired
	MockMvc mvc;

	private int status(String token) throws Exception {
		return mvc.perform(get("/api/notifications/unread-count").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
				.andReturn().getResponse().getStatus();
	}

	@Test
	void aTokenSignedByANewKeyIsAcceptedAfterTheCoreServiceRestartedWithoutRestartingThisService() throws Exception {
		assertThat(status(Tokens.valid(KEY, "1"))).isEqualTo(200);

		RSAKey restarted = Tokens.newKey();
		OWN_JWKS.publish(restarted);
		Thread.sleep(1_100); // the refetch cooldown since the last fetch

		assertThat(status(Tokens.valid(restarted, "1"))).as("a new kid makes the service fetch the key set again").isEqualTo(200);
		assertThat(status(Tokens.valid(KEY, "1"))).as("the old key is gone from the set").isEqualTo(401);
	}

	@Test
	void aStreamOfUnknownKeyIdsDoesNotBecomeAStreamOfFetches() throws Exception {
		OWN_JWKS.publish(KEY); // the other test may have rotated it
		Thread.sleep(1_100);
		assertThat(status(Tokens.valid(Tokens.newKeyFast(), "1"))).isEqualTo(401); // refreshes the cached set
		assertThat(status(Tokens.valid(KEY, "1"))).isEqualTo(200);
		int before = OWN_JWKS.fetches();

		for (int i = 0; i < 40; i++) {
			assertThat(status(Tokens.valid(Tokens.newKeyFast(), "1"))).isEqualTo(401);
		}

		assertThat(OWN_JWKS.fetches() - before).as("fetches caused by 40 unknown key ids").isLessThanOrEqualTo(2);
	}

}
