package com.instaklon.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.io.IOException;
import java.net.ServerSocket;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the browser gets when an upstream is down or misbehaves. Not built on GatewayTestBase because that registers live
 * stubs for both routes and a subclass cannot override its properties.
 *
 * A refused connection means "the service cannot answer right now": 503, with the same JSON shape as the limiter's 429
 * and with CORS headers, otherwise the browser reports an opaque network error instead of a status the frontend can
 * act on. Timeouts and bad answers are in UpstreamMisbehavingTest.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
		"management.server.port=0",
		"management.tracing.export.otlp.enabled=false"
})
@AutoConfigureWebTestClient
class UpstreamDownTest {

	static final String FRONTEND_ORIGIN = "http://localhost:5173";

	static final com.nimbusds.jose.jwk.RSAKey KEY = Tokens.newKey();
	static final JwksStub JWKS = new JwksStub(KEY);
	static final String DEAD = deadUri();

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add("GATEWAY_JWKS_URI", JWKS::uri);
		registry.add("GATEWAY_MONOLITH_URI", () -> DEAD);
		registry.add("GATEWAY_MODERATION_URI", () -> DEAD);
		registry.add("GATEWAY_IDENTITY_URI", () -> DEAD);
		registry.add("spring.data.redis.host", SharedRedis::host);
		registry.add("spring.data.redis.port", SharedRedis::port);
	}

	@Autowired
	WebTestClient client;

	private static final String AUTH = "Bearer " + Tokens.valid(KEY, "7");

	private static String deadUri() {
		try (ServerSocket socket = new ServerSocket(0)) {
			return "http://127.0.0.1:" + socket.getLocalPort();
		}
		catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	@Test
	void aRefusedConnectionToTheMonolithIs503WithTheJsonShapeAndCorsHeaders() {
		client.get().uri("/api/feed").header(HttpHeaders.AUTHORIZATION, AUTH).header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN).exchange()
				.expectStatus().isEqualTo(503)
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
				.expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONTEND_ORIGIN)
				.expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true")
				.expectBody().jsonPath("$.error").isEqualTo("service unavailable, try again later");
	}

	@Test
	void aRefusedConnectionToModerationServiceIs503Too() {
		client.get().uri("/api/admin/moderation/flagged").header(HttpHeaders.AUTHORIZATION, AUTH).header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN).exchange()
				.expectStatus().isEqualTo(503)
				.expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONTEND_ORIGIN)
				.expectBody().jsonPath("$.error").isEqualTo("service unavailable, try again later");
	}

	@Test
	void aPublicPathAnswers503Too() {
		// /api/auth/login is identity-service's since ADR-0017 step 4b.
		client.post().uri("/api/auth/login").header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN).exchange()
				.expectStatus().isEqualTo(503)
				.expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONTEND_ORIGIN);
	}

}
