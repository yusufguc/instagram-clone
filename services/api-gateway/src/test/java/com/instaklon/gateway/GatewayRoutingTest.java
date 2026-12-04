package com.instaklon.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The gateway is tested against a stub that stands in for core-service, so what is checked is the gateway's own
 * behaviour: which paths are forwarded and unchanged, who answers preflights, and what the upstream is told about the
 * caller.
 */
class GatewayRoutingTest extends GatewayTestBase {

	@DynamicPropertySource
	static void keys(DynamicPropertyRegistry registry) {
		sharedJwks(registry);
		sharedRedis(registry);
	}

	private static final String AUTH = bearer(Tokens.valid(KEY, "7"));

	@LocalManagementPort
	int managementPort;

	@Test
	void apiRequestsReachTheCoreServiceWithTheirPathAndQueryUnchanged() {
		client.get().uri("/api/users/search?q=yusuf").header(HttpHeaders.AUTHORIZATION, AUTH).exchange()
				.expectStatus().isOk()
				.expectBody(String.class).isEqualTo("upstream:/api/users/search?q=yusuf");

		assertThat(UPSTREAM.seen()).singleElement().satisfies(seen -> assertThat(seen.uri()).isEqualTo("/api/users/search?q=yusuf"));
	}

	@Test
	void theAdminReviewPathsGoToModerationServiceAndNothingElseDoes() {
		String[] admin = { "/api/admin/moderation/flagged?limit=5", "/api/admin/moderation/flagged/count",
				"/api/admin/moderation/rejected?before=9", "/api/admin/moderation/posts/3/approve" };
		for (String path : admin) {
			client.method(path.contains("/posts/") ? HttpMethod.POST : HttpMethod.GET).uri(path).header(HttpHeaders.AUTHORIZATION, AUTH)
					.exchange().expectStatus().isOk().expectBody(String.class).isEqualTo("moderation:" + path);
		}
		client.get().uri("/api/feed").header(HttpHeaders.AUTHORIZATION, AUTH).exchange().expectStatus().isOk();
		client.get().uri("/api/admin/other").header(HttpHeaders.AUTHORIZATION, AUTH).exchange().expectStatus().isOk();

		assertThat(MODERATION.seen()).extracting(UpstreamStub.Seen::uri).containsExactly(admin);
		assertThat(UPSTREAM.seen()).extracting(UpstreamStub.Seen::uri).containsExactly("/api/feed", "/api/admin/other");
	}

	@Test
	void theNotificationPathsGoToNotificationServiceAndNotToTheCoreService() {
		String[] notifications = { "/api/notifications", "/api/notifications?limit=5&before=9", "/api/notifications/unread-count",
				"/api/notifications/read-all", "/api/notifications/3/read" };
		for (String path : notifications) {
			client.method(path.endsWith("read-all") || path.endsWith("/read") ? HttpMethod.POST : HttpMethod.GET).uri(path)
					.header(HttpHeaders.AUTHORIZATION, AUTH).exchange().expectStatus().isOk()
					.expectBody(String.class).isEqualTo("notification:" + path);
		}

		assertThat(NOTIFICATION.seen()).extracting(UpstreamStub.Seen::uri).containsExactly(notifications);
		assertThat(UPSTREAM.seen()).as("core-service sees none of them").isEmpty();
		assertThat(MODERATION.seen()).isEmpty();
	}

	@Test
	void theUploadPathGoesToMediaServiceAndNotToTheCoreService() {
		for (String path : List.of("/api/media", "/api/media/")) {
			client.post().uri(path).header(HttpHeaders.AUTHORIZATION, AUTH).exchange().expectStatus().isOk()
					.expectBody(String.class).isEqualTo("media:" + path);
		}

		assertThat(MEDIA.seen()).extracting(UpstreamStub.Seen::uri).containsExactly("/api/media", "/api/media/");
		assertThat(UPSTREAM.seen()).as("core-service sees none of them").isEmpty();
	}

	@Test
	void aPhotoOfTenMegabytesPassesThroughTheGatewayUntouched() {
		byte[] body = new byte[10 * 1024 * 1024 + 512 * 1024];
		new java.util.Random(3).nextBytes(body);

		client.post().uri("/api/media").header(HttpHeaders.AUTHORIZATION, AUTH).header(HttpHeaders.CONTENT_TYPE, "multipart/form-data; boundary=x")
				.bodyValue(body).exchange().expectStatus().isOk();

		assertThat(MEDIA.seen()).singleElement().satisfies(seen -> assertThat(seen.bodyBytes()).isEqualTo(body.length));
	}

	@Test
	void theUploadNeedsATokenAtTheEdge() {
		client.post().uri("/api/media").exchange().expectStatus().isUnauthorized();

		assertThat(MEDIA.seen()).isEmpty();
	}

	@Test
	void theAuthPathsGoToIdentityServiceAndNotToTheCoreService() {
		String[] auth = { "/api/auth/register", "/api/auth/login", "/api/auth/refresh", "/api/auth/logout", "/api/auth/", "/api/auth/anything/else" };
		for (String path : auth) {
			client.post().uri(path).exchange().expectStatus().isOk().expectBody(String.class).isEqualTo("identity:" + path);
		}

		assertThat(IDENTITY.seen()).extracting(UpstreamStub.Seen::uri).containsExactly(auth);
		assertThat(UPSTREAM.seen()).as("core-service sees none of them").isEmpty();
	}

	@Test
	void pathsThatOnlyLookLikeTheAuthOnesStayWithTheCoreService() {
		// /api/authx and /api/authors are core-service's, as /api/mediax is: the route owns /api/auth and what is under it.
		String[] others = { "/api/authx", "/api/authors", "/api/author/1", "/api/users/me/api/auth/x" };
		for (String path : others) {
			client.get().uri(path).header(HttpHeaders.AUTHORIZATION, AUTH).exchange().expectStatus().isOk()
					.expectBody(String.class).isEqualTo("upstream:" + path);
		}

		assertThat(UPSTREAM.seen()).extracting(UpstreamStub.Seen::uri).containsExactly(others);
		assertThat(IDENTITY.seen()).isEmpty();
	}

	@Test
	void theAuthPathsStillNeedNoTokenAtTheEdgeAndTheCookieAndQueryPassUnchanged() {
		client.post().uri("/api/auth/refresh?x=1").header(HttpHeaders.COOKIE, "refresh_token=abc").exchange().expectStatus().isOk()
				.expectHeader().valueEquals(HttpHeaders.SET_COOKIE, "refresh_token=abc; Path=/api/auth; HttpOnly");

		assertThat(IDENTITY.seen()).singleElement().satisfies(seen -> {
			assertThat(seen.uri()).isEqualTo("/api/auth/refresh?x=1");
			assertThat(seen.headers().getFirst(HttpHeaders.COOKIE)).isEqualTo("refresh_token=abc");
			assertThat(seen.headers().getFirst("X-Forwarded-For")).isIn("127.0.0.1", "0:0:0:0:0:0:0:1");
		});
	}

	@Test
	void theKeySetIsNotRoutedThroughTheGateway() {
		client.get().uri("/.well-known/jwks.json").exchange().expectStatus().isNotFound();

		assertThat(IDENTITY.seen()).isEmpty();
		assertThat(UPSTREAM.seen()).isEmpty();
	}

	@Test
	void theIdentityApiDocumentIsServedByIdentityServiceAtItsOwnPathWithoutAToken() {
		client.get().uri("/v3/api-docs/identity").exchange().expectStatus().isOk()
				.expectBody(String.class).isEqualTo("identity:/v3/api-docs");

		assertThat(IDENTITY.seen()).extracting(UpstreamStub.Seen::uri).containsExactly("/v3/api-docs");
		assertThat(UPSTREAM.seen()).as("core-service is not asked").isEmpty();
		assertThat(MEDIA.seen()).isEmpty();
	}

	@Test
	void theCatchAllStillSendsOtherPathsToTheCoreService() {
		// Paths that look close to the notification and media ones, and ordinary ones: none may leave for another service.
		String[] others = { "/api/notification", "/api/notificationsx", "/api/mediax", "/api/medias/1", "/api/users/me", "/api/feed", "/api/posts/3/like" };
		for (String path : others) {
			client.get().uri(path).header(HttpHeaders.AUTHORIZATION, AUTH).exchange().expectStatus().isOk()
					.expectBody(String.class).isEqualTo("upstream:" + path);
		}

		assertThat(UPSTREAM.seen()).extracting(UpstreamStub.Seen::uri).containsExactly(others);
		assertThat(NOTIFICATION.seen()).isEmpty();
		assertThat(MEDIA.seen()).isEmpty();
	}

	@Test
	void theNotificationPathsStillNeedATokenAtTheEdge() {
		client.get().uri("/api/notifications").exchange().expectStatus().isUnauthorized();
		client.get().uri("/api/notifications/unread-count").exchange().expectStatus().isUnauthorized();

		assertThat(NOTIFICATION.seen()).isEmpty();
	}

	@Test
	void theAdminReviewPathsStillNeedATokenAtTheEdge() {
		client.get().uri("/api/admin/moderation/flagged").exchange().expectStatus().isUnauthorized();

		assertThat(MODERATION.seen()).isEmpty();
	}

	@Test
	void theApiDocumentationIsRoutedToo() {
		client.get().uri("/swagger-ui/index.html").exchange().expectStatus().isOk();
		client.get().uri("/v3/api-docs").exchange().expectStatus().isOk();

		assertThat(UPSTREAM.seen()).extracting(UpstreamStub.Seen::uri).containsExactly("/swagger-ui/index.html", "/v3/api-docs");
	}

	@Test
	void theNotificationApiDocumentIsServedByNotificationServiceAtItsOwnPathWithoutAToken() {
		client.get().uri("/v3/api-docs/notifications").exchange().expectStatus().isOk()
				.expectBody(String.class).isEqualTo("notification:/v3/api-docs");

		assertThat(NOTIFICATION.seen()).extracting(UpstreamStub.Seen::uri).containsExactly("/v3/api-docs");
		assertThat(UPSTREAM.seen()).as("core-service is not asked").isEmpty();
	}

	@Test
	void theModerationApiDocumentIsServedByModerationServiceAtItsOwnPathWithoutAToken() {
		client.get().uri("/v3/api-docs/moderation").exchange().expectStatus().isOk()
				.expectBody(String.class).isEqualTo("moderation:/v3/api-docs");

		assertThat(MODERATION.seen()).extracting(UpstreamStub.Seen::uri).containsExactly("/v3/api-docs");
		assertThat(UPSTREAM.seen()).as("core-service is not asked").isEmpty();
		assertThat(NOTIFICATION.seen()).isEmpty();
	}

	@Test
	void theMediaApiDocumentIsServedByMediaServiceAtItsOwnPathWithoutAToken() {
		client.get().uri("/v3/api-docs/media").exchange().expectStatus().isOk()
				.expectBody(String.class).isEqualTo("media:/v3/api-docs");

		assertThat(MEDIA.seen()).extracting(UpstreamStub.Seen::uri).containsExactly("/v3/api-docs");
		assertThat(UPSTREAM.seen()).as("core-service is not asked").isEmpty();
		assertThat(NOTIFICATION.seen()).isEmpty();
		assertThat(MODERATION.seen()).isEmpty();
	}

	@Test
	void theCoreServicesApiDocumentStaysWhereItWas() {
		for (String path : List.of("/v3/api-docs", "/v3/api-docs/swagger-config", "/v3/api-docs/notificationsx", "/v3/api-docs/moderationx",
				"/v3/api-docs/mediax", "/v3/api-docs/identityx")) {
			client.get().uri(path).exchange().expectStatus().isOk().expectBody(String.class).isEqualTo("upstream:" + path);
		}

		assertThat(UPSTREAM.seen()).extracting(UpstreamStub.Seen::uri)
				.containsExactly("/v3/api-docs", "/v3/api-docs/swagger-config", "/v3/api-docs/notificationsx", "/v3/api-docs/moderationx",
						"/v3/api-docs/mediax", "/v3/api-docs/identityx");
		assertThat(IDENTITY.seen()).isEmpty();
		assertThat(NOTIFICATION.seen()).isEmpty();
		assertThat(MODERATION.seen()).isEmpty();
		assertThat(MEDIA.seen()).isEmpty();
	}

	@Test
	void pathsOutsideTheRoutesAreNotForwarded() {
		client.get().uri("/internal/secret").exchange().expectStatus().isNotFound();

		assertThat(UPSTREAM.seen()).isEmpty();
	}

	@Test
	void actuatorIsNotOnThePublicPortAndIsNotForwarded() {
		for (String path : List.of("/actuator/health", "/actuator/metrics", "/actuator/prometheus")) {
			client.get().uri(path).exchange().expectStatus().isNotFound();
		}

		assertThat(UPSTREAM.seen()).isEmpty();
	}

	@Test
	void actuatorLivesOnTheManagementPort() {
		WebTestClient management = WebTestClient.bindToServer().baseUrl("http://localhost:" + managementPort).build();

		management.get().uri("/actuator/health/readiness").exchange().expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("UP");
		management.get().uri("/actuator/prometheus").exchange().expectStatus().isOk();
	}

	@Test
	void theRefreshCookieComesBackToTheBrowserUntouched() {
		// From identity-service now; the stub sets the cookie the way the services do.
		client.post().uri("/api/auth/refresh").exchange()
				.expectHeader().valueEquals(HttpHeaders.SET_COOKIE, "refresh_token=abc; Path=/api/auth; HttpOnly");
	}

	@Test
	void preflightFromTheFrontendOriginIsAnsweredByTheGateway() {
		client.method(HttpMethod.OPTIONS).uri("/api/auth/login")
				.header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN)
				.header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
				.header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type")
				.exchange()
				.expectStatus().is2xxSuccessful()
				.expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONTEND_ORIGIN)
				.expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true")
				.expectHeader().value(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, methods -> assertThat(methods).contains("POST"))
				.expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_MAX_AGE, "3600");

		assertThat(UPSTREAM.seen()).as("core-service never sees a preflight").isEmpty();
	}

	@Test
	void preflightFromAnUnknownOriginIsRejected() {
		client.method(HttpMethod.OPTIONS).uri("/api/auth/login")
				.header(HttpHeaders.ORIGIN, "http://evil.example")
				.header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
				.exchange()
				.expectStatus().isForbidden()
				.expectHeader().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN);

		assertThat(UPSTREAM.seen()).isEmpty();
	}

	@Test
	void aRequestFromAnUnknownOriginIsRejectedBeforeItReachesTheCoreService() {
		client.post().uri("/api/auth/refresh").header(HttpHeaders.ORIGIN, "http://evil.example").exchange()
				.expectStatus().isForbidden();

		assertThat(UPSTREAM.seen()).isEmpty();
	}

	@Test
	void responsesForTheFrontendCarryExactlyOneSetOfCorsHeaders() {
		client.get().uri("/api/users/me").header(HttpHeaders.AUTHORIZATION, AUTH).header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN).exchange()
				.expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONTEND_ORIGIN)
				.expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true");
	}

	@Test
	void theCoreServiceIsToldWhoCalledAndAForgedForwardedForIsReplaced() {
		client.get().uri("/api/feed").header(HttpHeaders.AUTHORIZATION, AUTH)
				.header("X-Forwarded-For", "6.6.6.6")
				.exchange().expectStatus().isOk();

		HttpHeaders headers = UPSTREAM.seen().get(0).headers();
		assertThat(headers.get("X-Forwarded-For")).as("one value: the address the gateway saw").hasSize(1);
		assertThat(headers.getFirst("X-Forwarded-For")).doesNotContain("6.6.6.6").isIn("127.0.0.1", "0:0:0:0:0:0:0:1");
		assertThat(headers.getFirst("X-Forwarded-Proto")).isEqualTo("http");
		assertThat(headers.containsHeader("Forwarded")).as("one scheme only").isFalse();
	}

}
