package com.instaklon.gateway;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The gateway is tested against a stub that stands in for the monolith, so what is checked is the gateway's own
 * behaviour: which paths are forwarded and unchanged, who answers preflights, and what the upstream is told about the
 * caller.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "management.server.port=0")
@AutoConfigureWebTestClient
class GatewayRoutingTest {

	private static final String FRONTEND_ORIGIN = "http://localhost:5173";

	private record Seen(String method, String uri, HttpHeaders headers) {
	}

	private static final List<Seen> SEEN = new CopyOnWriteArrayList<>();
	private static final HttpServer UPSTREAM = startUpstream();

	private static HttpServer startUpstream() {
		try {
			HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			server.createContext("/", exchange -> {
				HttpHeaders headers = new HttpHeaders();
				exchange.getRequestHeaders().forEach(headers::addAll);
				SEEN.add(new Seen(exchange.getRequestMethod(), exchange.getRequestURI().toString(), headers));
				byte[] body = ("upstream:" + exchange.getRequestURI()).getBytes(StandardCharsets.UTF_8);
				exchange.getResponseHeaders().add("Set-Cookie", "refresh_token=abc; Path=/api/auth; HttpOnly");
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
	static void upstream(DynamicPropertyRegistry registry) {
		registry.add("GATEWAY_MONOLITH_URI", () -> "http://127.0.0.1:" + UPSTREAM.getAddress().getPort());
	}

	@AfterAll
	static void stopUpstream() {
		UPSTREAM.stop(0);
	}

	@Autowired
	WebTestClient client;

	@LocalManagementPort
	int managementPort;

	@BeforeEach
	void forgetRequests() {
		SEEN.clear();
	}

	@Test
	void apiRequestsReachTheMonolithWithTheirPathAndQueryUnchanged() {
		client.get().uri("/api/users/search?q=yusuf").exchange()
				.expectStatus().isOk()
				.expectBody(String.class).isEqualTo("upstream:/api/users/search?q=yusuf");

		assertThat(SEEN).singleElement().satisfies(seen -> assertThat(seen.uri()).isEqualTo("/api/users/search?q=yusuf"));
	}

	@Test
	void theApiDocumentationIsRoutedToo() {
		client.get().uri("/swagger-ui/index.html").exchange().expectStatus().isOk();
		client.get().uri("/v3/api-docs").exchange().expectStatus().isOk();

		assertThat(SEEN).extracting(Seen::uri).containsExactly("/swagger-ui/index.html", "/v3/api-docs");
	}

	@Test
	void pathsOutsideTheRoutesAreNotForwarded() {
		client.get().uri("/internal/secret").exchange().expectStatus().isNotFound();

		assertThat(SEEN).isEmpty();
	}

	@Test
	void actuatorIsNotOnThePublicPortAndIsNotForwarded() {
		for (String path : List.of("/actuator/health", "/actuator/metrics", "/actuator/prometheus")) {
			client.get().uri(path).exchange().expectStatus().isNotFound();
		}

		assertThat(SEEN).isEmpty();
	}

	@Test
	void actuatorLivesOnTheManagementPort() {
		WebTestClient management = WebTestClient.bindToServer().baseUrl("http://localhost:" + managementPort).build();

		management.get().uri("/actuator/health/readiness").exchange().expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("UP");
		management.get().uri("/actuator/prometheus").exchange().expectStatus().isOk();
	}

	@Test
	void theRefreshCookieComesBackToTheBrowserUntouched() {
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

		assertThat(SEEN).as("the monolith never sees a preflight").isEmpty();
	}

	@Test
	void preflightFromAnUnknownOriginIsRejected() {
		client.method(HttpMethod.OPTIONS).uri("/api/auth/login")
				.header(HttpHeaders.ORIGIN, "http://evil.example")
				.header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
				.exchange()
				.expectStatus().isForbidden()
				.expectHeader().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN);

		assertThat(SEEN).isEmpty();
	}

	@Test
	void aRequestFromAnUnknownOriginIsRejectedBeforeItReachesTheMonolith() {
		client.post().uri("/api/auth/refresh").header(HttpHeaders.ORIGIN, "http://evil.example").exchange()
				.expectStatus().isForbidden();

		assertThat(SEEN).isEmpty();
	}

	@Test
	void responsesForTheFrontendCarryExactlyOneSetOfCorsHeaders() {
		client.get().uri("/api/users/me").header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN).exchange()
				.expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONTEND_ORIGIN)
				.expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true");
	}

	@Test
	void theMonolithIsToldWhoCalledAndAForgedForwardedForIsReplaced() {
		client.get().uri("/api/feed")
				.header("X-Forwarded-For", "6.6.6.6")
				.exchange().expectStatus().isOk();

		HttpHeaders headers = SEEN.get(0).headers();
		assertThat(headers.get("X-Forwarded-For")).as("one value: the address the gateway saw").hasSize(1);
		assertThat(headers.getFirst("X-Forwarded-For")).doesNotContain("6.6.6.6").isIn("127.0.0.1", "0:0:0:0:0:0:0:1");
		assertThat(headers.getFirst("X-Forwarded-Proto")).isEqualTo("http");
		assertThat(headers.containsHeader("Forwarded")).as("one scheme only").isFalse();
	}

}
