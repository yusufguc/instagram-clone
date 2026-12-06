package com.instaklon.gateway;

import com.nimbusds.jose.jwk.RSAKey;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;

import java.util.function.Function;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the gateway lets through to core-service. The public paths are those core-service permits without a token
 * (SecurityConfig), nothing more; on every other path a request without a good token ends at the gateway.
 */
class EdgeAuthenticationTest extends GatewayTestBase {

	@DynamicPropertySource
	static void keys(DynamicPropertyRegistry registry) {
		sharedJwks(registry);
		sharedRedis(registry);
	}

	@Test
	void aValidTokenIsForwardedAndTheAuthorizationHeaderIsStillThereForTheCoreServiceToCheckAgain() {
		String token = Tokens.valid(KEY, "42");

		client.get().uri("/api/feed").header(HttpHeaders.AUTHORIZATION, bearer(token)).exchange().expectStatus().isOk();

		assertThat(UPSTREAM.seen()).singleElement()
				.satisfies(seen -> assertThat(seen.headers().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo(bearer(token)));
	}

	@Test
	void aRequestWithoutATokenIsAnsweredWith401AndNotForwarded() {
		client.get().uri("/api/feed").exchange().expectStatus().isUnauthorized();

		assertThat(UPSTREAM.seen()).isEmpty();
	}

	@Test
	void theRejectionHasTheServicesJsonShapeSoTheFrontendRefreshesOnIt() {
		client.get().uri("/api/feed").header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN).exchange()
				.expectStatus().isUnauthorized()
				.expectHeader().contentTypeCompatibleWith(org.springframework.http.MediaType.APPLICATION_JSON)
				.expectBody().json("{\"error\":\"missing or invalid access token\"}", true);
	}

	@Test
	void theRejectionIsReadableByTheBrowserBecauseItCarriesCorsHeaders() {
		client.get().uri("/api/feed").header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN).exchange()
				.expectStatus().isUnauthorized()
				.expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONTEND_ORIGIN)
				.expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true");
	}

	static Stream<Arguments> badTokens() {
		RSAKey stranger = Tokens.newKey();
		return Stream.of(
				arguments("tampered payload", key -> Tokens.tampered(key, "42")),
				arguments("expired", key -> Tokens.expired(key, "42")),
				arguments("HS256 with a real kid", key -> Tokens.hs256(key, "42")),
				arguments("wrong issuer", key -> Tokens.wrongIssuer(key, "42")),
				arguments("alg none", key -> Tokens.unsigned("42")),
				arguments("signed by a key core-service never published", key -> Tokens.valid(stranger, "42")),
				arguments("not a token", key -> "garbage"));
	}

	private static Arguments arguments(String name, Function<RSAKey, String> token) {
		return Arguments.of(name, token);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("badTokens")
	void aBadTokenOnAProtectedPathIsAnsweredWith401AndNotForwarded(String name, Function<RSAKey, String> token) {
		client.get().uri("/api/feed").header(HttpHeaders.AUTHORIZATION, bearer(token.apply(KEY))).exchange()
				.expectStatus().isUnauthorized()
				.expectBody().json("{\"error\":\"missing or invalid access token\"}", true);

		assertThat(UPSTREAM.seen()).isEmpty();
	}

	@Test
	void everyPublicPathPassesWithoutAToken() {
		client.post().uri("/api/auth/login").exchange().expectStatus().isOk();
		client.post().uri("/api/auth/register").exchange().expectStatus().isOk();
		client.post().uri("/api/auth/refresh").exchange().expectStatus().isOk();
		client.post().uri("/api/auth/logout").exchange().expectStatus().isOk();
		client.get().uri("/swagger-ui/index.html").exchange().expectStatus().isOk();
		client.get().uri("/swagger-ui.html").exchange().expectStatus().isOk();
		client.get().uri("/v3/api-docs").exchange().expectStatus().isOk();
		client.get().uri("/v3/api-docs/swagger-config").exchange().expectStatus().isOk();

		assertThat(IDENTITY.seen()).as("the auth paths are identity-service's").hasSize(4);
		assertThat(UPSTREAM.seen()).as("Swagger and the API documents are core-service's").hasSize(4);
	}

	@Test
	void aBadTokenOnAPublicPathIsIgnoredAsTheCoreServiceDoesAndTheRequestIsForwarded() {
		client.post().uri("/api/auth/refresh").header(HttpHeaders.AUTHORIZATION, bearer(Tokens.expired(KEY, "42"))).exchange()
				.expectStatus().isOk();

		assertThat(IDENTITY.seen()).hasSize(1);
		assertThat(UPSTREAM.seen()).isEmpty();
	}

	@Test
	void anAuthPathLookalikeIsNotPublic() {
		client.get().uri("/api/authors").exchange().expectStatus().isUnauthorized();
		client.get().uri("/api/users/me/api/auth/x").exchange().expectStatus().isUnauthorized();

		assertThat(UPSTREAM.seen()).isEmpty();
	}

	@Test
	void aPreflightForAProtectedPathNeedsNoTokenAndIsAnsweredByTheGateway() {
		client.method(HttpMethod.OPTIONS).uri("/api/feed")
				.header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN)
				.header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
				.header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization")
				.exchange()
				.expectStatus().is2xxSuccessful()
				.expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONTEND_ORIGIN);

		assertThat(UPSTREAM.seen()).isEmpty();
	}

	@Test
	void theAdminAreaIsLeftToTheCoreServiceBecauseTheGatewayChecksWhoYouAreNotWhatYouMayDo() {
		client.get().uri("/api/admin/posts").header(HttpHeaders.AUTHORIZATION, bearer(Tokens.valid(KEY, "42"))).exchange()
				.expectStatus().isOk();

		assertThat(UPSTREAM.seen()).hasSize(1);
	}

}
