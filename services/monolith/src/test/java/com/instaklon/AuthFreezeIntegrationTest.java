package com.instaklon;

import com.instaklon.identitymove.AuthFreeze;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The auth freeze (ADR-0017 step 4a): only /api/auth/** answers 503 with a Retry-After, everything else keeps working, and the
 * switch is on the management port only.
 */
class AuthFreezeIntegrationTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	AuthFreeze freeze;

	@LocalManagementPort
	int managementPort;

	@AfterEach
	void unfreeze() {
		freeze.unfreeze();
	}

	private String management(String path) {
		return "http://localhost:" + managementPort + path;
	}

	private ResponseEntity<Map> setFrozen(boolean frozen) {
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.APPLICATION_JSON);
		return restTemplate.exchange(management("/actuator/authfreeze"), HttpMethod.POST,
				new HttpEntity<>(Map.of("frozen", frozen), headers), Map.class);
	}

	private AuthResponse register(String name) {
		return restTemplate.postForEntity("/api/auth/register", new RegisterRequest(name, name + "@example.com", "password123"),
				AuthResponse.class).getBody();
	}

	private static String unique() {
		return "frz" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
	}

	private void assertPaused(ResponseEntity<String> response) {
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
		assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("5");
		assertThat(response.getHeaders().getContentType().toString()).startsWith("application/json");
		assertThat(response.getBody()).contains("\"error\"");
	}

	private HttpEntity<Map<String, String>> json(Map<String, String> body) {
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.APPLICATION_JSON);
		return new HttpEntity<>(body, headers);
	}

	@Test
	void theFreezeIsOffUntilSomeoneTurnsItOn() {
		assertThat(freeze.isFrozen()).isFalse();
		assertThat(restTemplate.getForObject(management("/actuator/authfreeze"), Map.class)).containsEntry("frozen", false);
	}

	@Test
	void whenFrozenRegisterLoginRefreshAndLogoutAnswer503WithRetryAfter() {
		setFrozen(true);

		assertPaused(restTemplate.exchange("/api/auth/register", HttpMethod.POST,
				json(Map.of("username", unique(), "email", unique() + "@example.com", "password", "password123")), String.class));
		assertPaused(restTemplate.exchange("/api/auth/login", HttpMethod.POST,
				json(Map.of("email", "someone@example.com", "password", "password123")), String.class));
		assertPaused(restTemplate.exchange("/api/auth/refresh", HttpMethod.POST, HttpEntity.EMPTY, String.class));
		assertPaused(restTemplate.exchange("/api/auth/logout", HttpMethod.POST, HttpEntity.EMPTY, String.class));
		// an invalid body does not get another answer while frozen
		assertPaused(restTemplate.exchange("/api/auth/register", HttpMethod.POST, json(Map.of("username", "")), String.class));
	}

	@Test
	void whenFrozenTheRestOfTheApiAndTheKeySetKeepWorking() {
		AuthResponse me = register(unique());
		setFrozen(true);

		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(me.accessToken());
		assertThat(restTemplate.exchange("/api/feed", HttpMethod.GET, new HttpEntity<>(headers), String.class).getStatusCode())
				.isEqualTo(HttpStatus.OK);
		assertThat(restTemplate.exchange("/api/users/me", HttpMethod.GET, new HttpEntity<>(headers), String.class).getStatusCode())
				.isEqualTo(HttpStatus.OK);
		ResponseEntity<String> jwks = restTemplate.getForEntity("/.well-known/jwks.json", String.class);
		assertThat(jwks.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(jwks.getBody()).contains("\"keys\"");
	}

	@Test
	void unfreezingBringsAuthBack() {
		setFrozen(true);
		assertThat(setFrozen(false).getBody()).containsEntry("frozen", false);

		assertThat(register(unique()).accessToken()).isNotBlank();
	}

	@Test
	void theSwitchIsNotReachableOnThePublicPort() {
		AuthResponse me = register(unique());

		ResponseEntity<String> anonymous = restTemplate.getForEntity("/actuator/authfreeze", String.class);
		assertThat(anonymous.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(me.accessToken());
		headers.setContentType(MediaType.APPLICATION_JSON);
		for (HttpMethod method : new HttpMethod[] { HttpMethod.GET, HttpMethod.POST }) {
			ResponseEntity<String> signedIn = restTemplate.exchange("/actuator/authfreeze", method,
					new HttpEntity<>("{\"frozen\":true}", headers), String.class);
			assertThat(signedIn.getStatusCode().is2xxSuccessful()).as("%s with a valid token", method).isFalse();
		}
		assertThat(freeze.isFrozen()).isFalse();
		assertThat(restTemplate.getForEntity("/actuator/identityexport", String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void aMissingValueIsRefusedAndTheStateKept() {
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.APPLICATION_JSON);
		ResponseEntity<Map> response = restTemplate.exchange(management("/actuator/authfreeze"), HttpMethod.POST,
				new HttpEntity<>(Map.of(), headers), Map.class);
		assertThat(response.getStatusCode().is2xxSuccessful()).isFalse();
		assertThat(freeze.isFrozen()).isFalse();
	}

}
