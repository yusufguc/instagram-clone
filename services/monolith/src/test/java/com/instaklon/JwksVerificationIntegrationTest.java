package com.instaklon;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.instaklon.common.security.JwtKeys;
import com.instaklon.common.security.JwtService;
import com.instaklon.common.security.UserPrincipal;
import com.instaklon.user.Role;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ADR-0017 step 3: core verifies access tokens through a JWKS URI like the other services, not with its own key. Here the
 * URI points at a stub that publishes someone else's key, which is what identity-service will be after the switch: the
 * monolith's own tokens stop being accepted and that key's tokens are, with no code change.
 */
class JwksVerificationIntegrationTest extends IntegrationTestBase {

	/** The key identity-service would sign with: not the monolith's. */
	static final JwtKeys IDENTITY_KEYS = JwtKeys.generate("identity-key");

	static final HttpServer JWKS_STUB = jwksStub();

	private static HttpServer jwksStub() {
		try {
			HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			byte[] body = new ObjectMapper().writeValueAsString(IDENTITY_KEYS.jwks()).getBytes(StandardCharsets.UTF_8);
			server.createContext("/.well-known/jwks.json", exchange -> {
				exchange.getResponseHeaders().add("Content-Type", "application/json");
				exchange.sendResponseHeaders(200, body.length);
				exchange.getResponseBody().write(body);
				exchange.close();
			});
			server.start();
			return server;
		}
		catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	@DynamicPropertySource
	static void jwksUri(DynamicPropertyRegistry registry) {
		registry.add("app.auth.jwks-uri", () -> "http://127.0.0.1:" + JWKS_STUB.getAddress().getPort() + "/.well-known/jwks.json");
	}

	@AfterAll
	static void stop() {
		JWKS_STUB.stop(0);
	}

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	JwtService monolithSigner;

	private int status(String token) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(token);
		return restTemplate.exchange("/api/follow-requests/count", HttpMethod.GET, new HttpEntity<>(headers), String.class)
				.getStatusCode().value();
	}

	private static String token(JwtKeys keys, long expiresInMs) {
		long now = System.currentTimeMillis();
		return Jwts.builder().header().keyId(keys.kid()).and().issuer("instaklon").subject("31337").claim("email", "x@example.com")
				.claim("role", "USER").issuedAt(new Date(now - 600_000)).expiration(new Date(now + expiresInMs))
				.signWith(keys.signingKey(), Jwts.SIG.RS256).compact();
	}

	@Test
	void aTokenSignedByTheKeyInTheConfiguredJwksIsAccepted() {
		assertThat(status(token(IDENTITY_KEYS, 60_000))).isEqualTo(200);
	}

	@Test
	void aTokenSignedByAKeyThatIsNotInTheJwksIs401() {
		assertThat(status(token(JwtKeys.generate("identity-key"), 60_000))).as("same kid, other key").isEqualTo(401);
		assertThat(status(token(JwtKeys.generate("unknown"), 60_000))).as("unknown kid").isEqualTo(401);
	}

	@Test
	void theMonolithsOwnTokensAreNotAcceptedWhenTheJwksIsAnotherServices() {
		AuthResponse user = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("jwks_own", "jwks_own@example.com", "password123"), AuthResponse.class).getBody();

		// It still signs (and /api/auth/** still works), but what it signs is only as good as the key set that is read.
		assertThat(user.accessToken()).isNotBlank();
		assertThat(status(user.accessToken())).isEqualTo(401);
	}

	@Test
	void anExpiredTokenIs401() {
		assertThat(status(token(IDENTITY_KEYS, -60_000))).isEqualTo(401);
	}

	@Test
	void noTokenAndGarbageAre401() {
		assertThat(restTemplate.getForEntity("/api/follow-requests/count", String.class).getStatusCode().value()).isEqualTo(401);
		assertThat(status("not-a-token")).isEqualTo(401);
	}

	@Test
	void theMonolithStillSignsWithItsOwnKey() {
		String own = monolithSigner.generateToken(new UserPrincipal(1L, "a@example.com", Role.USER));

		assertThat(own.split("\\.")).hasSize(3);
	}

}
