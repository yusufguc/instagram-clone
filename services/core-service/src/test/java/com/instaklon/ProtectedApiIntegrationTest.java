package com.instaklon;

import com.instaklon.support.TestAccounts.Account;
import com.instaklon.user.dto.UserResponse;
import com.instaklon.user.dto.UserSummaryResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Covers the auth gate itself: a protected endpoint refuses an unauthenticated request, and a token of identity-service
 * (here the test identity's) unlocks it. Signing in, refreshing and signing out are identity-service's (ADR-0017).
 */
class ProtectedApiIntegrationTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Test
	void protectedEndpointRejectsRequestsWithoutAToken() {
		ResponseEntity<String> response = restTemplate.getForEntity("/api/users/1", String.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void aValidAccessTokenUnlocksAProtectedEndpoint() {
		Account user = accounts.register("authuser", "auth@example.com");

		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(user.accessToken());
		ResponseEntity<String> profileResponse = restTemplate.exchange(
				"/api/users/" + user.userId(), HttpMethod.GET, new HttpEntity<>(headers), String.class);
		assertThat(profileResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
	}

	@Test
	void onlyTheOwnerSeesTheirOwnEmail() {
		Account me = registerAndGetTokens("email_owner", "email_owner@example.com");
		Account stranger = registerAndGetTokens("email_stranger", "email_stranger@example.com");

		ResponseEntity<UserResponse> meResponse = restTemplate.exchange(
				"/api/users/me", HttpMethod.GET, new HttpEntity<>(authHeaders(me.accessToken())), UserResponse.class);
		assertThat(meResponse.getBody().email()).isEqualTo("email_owner@example.com");

		ResponseEntity<String> strangerViewRaw = restTemplate.exchange(
				"/api/users/" + me.userId(), HttpMethod.GET,
				new HttpEntity<>(authHeaders(stranger.accessToken())), String.class);
		assertThat(strangerViewRaw.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(strangerViewRaw.getBody()).doesNotContain("email_owner@example.com");

		ResponseEntity<UserSummaryResponse> strangerView = restTemplate.exchange(
				"/api/users/" + me.userId(), HttpMethod.GET,
				new HttpEntity<>(authHeaders(stranger.accessToken())), UserSummaryResponse.class);
		assertThat(strangerView.getBody().username()).isEqualTo("email_owner");
	}

	private Account registerAndGetTokens(String username, String email) {
		return accounts.register(username, email);
	}

	private HttpHeaders authHeaders(String accessToken) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(accessToken);
		return headers;
	}

	private static final String FRONTEND_ORIGIN = "http://localhost:5173";

	// CORS is the api-gateway's job (ADR-0009). core-service adds none of its own, so a response that went through the
	// gateway never carries two sets of CORS headers.
	@Test
	void theCoreServiceAddsNoCorsHeadersOfItsOwn() {
		HttpHeaders headers = new HttpHeaders();
		headers.set(HttpHeaders.ORIGIN, FRONTEND_ORIGIN);

		ResponseEntity<String> response = restTemplate.exchange("/api/users/me", HttpMethod.GET,
				new HttpEntity<>(headers), String.class);

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
		assertThat(response.getHeaders().getAccessControlAllowOrigin()).isNull();
		assertThat(response.getHeaders().getAccessControlAllowCredentials()).isFalse();
	}

}
