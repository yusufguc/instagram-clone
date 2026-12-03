package com.instaklon.identity;

import com.instaklon.events.Topics;
import com.instaklon.events.identity.IdentityImportEnd;
import com.instaklon.identity.auth.dto.LoginRequest;
import com.instaklon.identity.auth.dto.RegisterRequest;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * ADR-0017 step 4b: with app.import.required=true the auth API answers 503 until an import run is DONE. The tests run in order in
 * one context: the gate stays open once it has opened, so the closed checks come first.
 */
@TestPropertySource(properties = { "app.import.required=true", "app.import.recheck-interval=PT0S" })
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ImportGateIntegrationTest extends IdentityIntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	KafkaTemplate<String, Object> kafkaTemplate;

	private void assertClosed(ResponseEntity<String> response, String what) {
		assertThat(response.getStatusCode()).as(what).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
		assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).as(what).isEqualTo("5");
		assertThat(response.getBody()).as(what).contains("accounts are being moved to this service, try again shortly");
	}

	@Test
	@Order(1)
	void everyAuthEndpointAnswers503WithRetryAfterWhileNoRunIsDone() {
		jdbc.execute("TRUNCATE users, refresh_tokens, identity_import_runs, outbox_events RESTART IDENTITY CASCADE");

		assertClosed(restTemplate.postForEntity("/api/auth/register", new RegisterRequest("gated", "gated@example.com", "password123"), String.class), "register");
		assertClosed(restTemplate.postForEntity("/api/auth/login", new LoginRequest("gated@example.com", "password123"), String.class), "login");
		assertClosed(restTemplate.postForEntity("/api/auth/refresh", new HttpEntity<Void>(cookie()), String.class), "refresh");
		assertClosed(restTemplate.postForEntity("/api/auth/logout", new HttpEntity<Void>(cookie()), String.class), "logout");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM users", Long.class)).as("nothing was registered").isZero();
	}

	@Test
	@Order(2)
	void theKeySetAndTheApiDocumentStayOpenWhileClosed() {
		assertThat(restTemplate.getForEntity("/.well-known/jwks.json", String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(restTemplate.getForEntity("/v3/api-docs", String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
	}

	@Test
	@Order(3)
	void anEmptyRunOf000IsDoneAndOpensTheGate() {
		String run = "gate-" + UUID.randomUUID();
		try {
			kafkaTemplate.send(Topics.IDENTITY_IMPORTS, run, new IdentityImportEnd(run, 0, 0, 0)).get();
		}
		catch (Exception e) {
			throw new IllegalStateException(e);
		}
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(
				jdbc.queryForList("SELECT state FROM identity_import_runs WHERE run_id = ?", String.class, run)).containsExactly("DONE"));

		ResponseEntity<String> registered = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("opened", "opened@example.com", "password123"), String.class);
		assertThat(registered.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		assertThat(restTemplate.postForEntity("/api/auth/login", new LoginRequest("opened@example.com", "password123"), String.class)
				.getStatusCode()).isEqualTo(HttpStatus.OK);
	}

	@Test
	@Order(4)
	void onceOpenItStaysOpenEvenIfTheRunTableIsEmptied() {
		jdbc.execute("DELETE FROM identity_import_runs");

		assertThat(restTemplate.postForEntity("/api/auth/login", new LoginRequest("opened@example.com", "password123"), String.class)
				.getStatusCode()).isEqualTo(HttpStatus.OK);
	}

	private static HttpHeaders cookie() {
		HttpHeaders headers = new HttpHeaders();
		headers.add(HttpHeaders.COOKIE, "refresh_token=1.abc");
		return headers;
	}

}
