package com.instaklon;

import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.LoginRequest;
import com.instaklon.user.dto.RegisterRequest;
import com.instaklon.user.dto.UserResponse;
import com.instaklon.user.dto.UserSummaryResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Covers the auth gate itself: a protected endpoint refuses an
 * unauthenticated request, register+login produce a working access
 * token, and that token unlocks the same endpoint.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@ActiveProfiles("test")
class AuthIntegrationTest {

	@Container
	@ServiceConnection
	static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

	@Container
	@ServiceConnection
	static KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.0"));

	@Container
	@ServiceConnection("redis")
	static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
			.withExposedPorts(6379);

	@Autowired
	TestRestTemplate restTemplate;

	@Test
	void protectedEndpointRejectsRequestsWithoutAToken() {
		ResponseEntity<String> response = restTemplate.getForEntity("/api/users/1", String.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void registerThenLoginBothProduceAWorkingAccessToken() {
		ResponseEntity<AuthResponse> registerResponse = restTemplate.postForEntity(
				"/api/auth/register",
				new RegisterRequest("authuser", "auth@example.com", "password123"),
				AuthResponse.class);
		assertThat(registerResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		Long userId = registerResponse.getBody().userId();

		ResponseEntity<AuthResponse> loginResponse = restTemplate.postForEntity(
				"/api/auth/login",
				new LoginRequest("auth@example.com", "password123"),
				AuthResponse.class);
		assertThat(loginResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
		String accessToken = loginResponse.getBody().accessToken();

		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(accessToken);
		ResponseEntity<String> profileResponse = restTemplate.exchange(
				"/api/users/" + userId, HttpMethod.GET, new HttpEntity<>(headers), String.class);
		assertThat(profileResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
	}

	@Test
	void onlyTheOwnerSeesTheirOwnEmail() {
		AuthResponse me = registerAndGetTokens("email_owner", "email_owner@example.com");
		AuthResponse stranger = registerAndGetTokens("email_stranger", "email_stranger@example.com");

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

	private AuthResponse registerAndGetTokens(String username, String email) {
		return restTemplate.postForEntity(
				"/api/auth/register", new RegisterRequest(username, email, "password123"), AuthResponse.class)
				.getBody();
	}

	private HttpHeaders authHeaders(String accessToken) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(accessToken);
		return headers;
	}

	private static final String FRONTEND_ORIGIN = "http://localhost:5173";

	private HttpHeaders preflightHeaders(String origin) {
		HttpHeaders headers = new HttpHeaders();
		headers.set(HttpHeaders.ORIGIN, origin);
		headers.set(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST");
		headers.set(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type");
		return headers;
	}

	@Test
	void preflightFromTheFrontendOriginIsAllowed() {
		ResponseEntity<String> response = restTemplate.exchange("/api/auth/login", HttpMethod.OPTIONS,
				new HttpEntity<>(preflightHeaders(FRONTEND_ORIGIN)), String.class);

		assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
		assertThat(response.getHeaders().getAccessControlAllowOrigin()).isEqualTo(FRONTEND_ORIGIN);
		assertThat(response.getHeaders().getAccessControlAllowMethods()).contains(HttpMethod.POST);
		assertThat(response.getHeaders().getAccessControlAllowCredentials()).isTrue();
	}

	@Test
	void preflightFromAnUnknownOriginIsRejected() {
		ResponseEntity<String> response = restTemplate.exchange("/api/auth/login", HttpMethod.OPTIONS,
				new HttpEntity<>(preflightHeaders("http://evil.example")), String.class);

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
		assertThat(response.getHeaders().getAccessControlAllowOrigin()).isNull();
	}

	// A browser can only read a 401 (to trigger a token refresh) if it carries CORS headers.
	@Test
	void unauthorizedResponsesStillCarryCorsHeadersForTheFrontend() {
		HttpHeaders headers = new HttpHeaders();
		headers.set(HttpHeaders.ORIGIN, FRONTEND_ORIGIN);

		ResponseEntity<String> response = restTemplate.exchange("/api/users/me", HttpMethod.GET,
				new HttpEntity<>(headers), String.class);

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
		assertThat(response.getHeaders().getAccessControlAllowOrigin()).isEqualTo(FRONTEND_ORIGIN);
	}

	private static String refreshSetCookie(ResponseEntity<?> response) {
		return response.getHeaders().get(HttpHeaders.SET_COOKIE).stream()
				.filter(c -> c.startsWith("refresh_token="))
				.findFirst()
				.orElseThrow(() -> new AssertionError("no refresh_token Set-Cookie header"));
	}

	// "refresh_token=<value>" as a browser would send it back.
	private static String cookieToSend(ResponseEntity<?> response) {
		String setCookie = refreshSetCookie(response);
		return setCookie.substring(0, setCookie.indexOf(';'));
	}

	private ResponseEntity<String> registerRaw(String username) {
		return restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest(username, username + "@example.com", "password123"), String.class);
	}

	private HttpEntity<Void> withCookie(String cookie, String origin) {
		HttpHeaders headers = new HttpHeaders();
		headers.add(HttpHeaders.COOKIE, cookie);
		if (origin != null) {
			headers.set(HttpHeaders.ORIGIN, origin);
		}
		return new HttpEntity<>(headers);
	}

	@Test
	void refreshTokenIsAnHttpOnlyCookieAndNeverInTheBody() {
		ResponseEntity<String> response = registerRaw("cookieuser");

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		assertThat(response.getBody()).doesNotContain("refreshToken");
		assertThat(refreshSetCookie(response))
				.contains("HttpOnly")
				.contains("SameSite=Strict")
				.contains("Path=/api/auth")
				.contains("Max-Age=604800")
				.doesNotContain("Secure");
	}

	@Test
	void refreshRotatesTheCookieAndAnImmediateRetryWithTheOldOneGetsTheSameNewOne() {
		String firstCookie = cookieToSend(registerRaw("rotateuser"));

		ResponseEntity<AuthResponse> refreshed = restTemplate.exchange("/api/auth/refresh", HttpMethod.POST,
				withCookie(firstCookie, null), AuthResponse.class);
		assertThat(refreshed.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(refreshed.getBody().accessToken()).isNotBlank();
		String secondCookie = cookieToSend(refreshed);
		assertThat(secondCookie).isNotEqualTo(firstCookie);

		ResponseEntity<String> profile = restTemplate.exchange("/api/users/me", HttpMethod.GET,
				new HttpEntity<>(authHeaders(refreshed.getBody().accessToken())), String.class);
		assertThat(profile.getStatusCode()).isEqualTo(HttpStatus.OK);

		// The response may not have reached the browser: a retry with the old cookie, soon enough, is answered
		// with the very same new cookie instead of signing the user out (see RefreshTokenGraceIntegrationTest).
		ResponseEntity<AuthResponse> retried = restTemplate.exchange("/api/auth/refresh", HttpMethod.POST,
				withCookie(firstCookie, null), AuthResponse.class);
		assertThat(retried.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(cookieToSend(retried)).isEqualTo(secondCookie);

		ResponseEntity<String> current = restTemplate.exchange("/api/auth/refresh", HttpMethod.POST,
				withCookie(secondCookie, null), String.class);
		assertThat(current.getStatusCode()).isEqualTo(HttpStatus.OK);
	}

	@Test
	void refreshWithoutACookieIsUnauthorized() {
		ResponseEntity<String> response = restTemplate.exchange("/api/auth/refresh", HttpMethod.POST,
				HttpEntity.EMPTY, String.class);

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void logoutRevokesTheRefreshTokenAndClearsTheCookie() {
		String cookie = cookieToSend(registerRaw("logoutuser"));

		ResponseEntity<String> logout = restTemplate.exchange("/api/auth/logout", HttpMethod.POST,
				withCookie(cookie, null), String.class);
		assertThat(logout.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
		assertThat(refreshSetCookie(logout)).contains("Max-Age=0");

		ResponseEntity<String> refreshed = restTemplate.exchange("/api/auth/refresh", HttpMethod.POST,
				withCookie(cookie, null), String.class);
		assertThat(refreshed.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

		ResponseEntity<String> logoutWithoutCookie = restTemplate.exchange("/api/auth/logout", HttpMethod.POST,
				HttpEntity.EMPTY, String.class);
		assertThat(logoutWithoutCookie.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
	}

	// CSRF: a cross-site page can make the browser attach the cookie, so the
	// server must refuse requests from origins it doesn't know, without
	// consuming the token.
	@Test
	void refreshFromAnUnknownOriginIsRejectedAndLeavesTheTokenUsable() {
		String cookie = cookieToSend(registerRaw("csrfuser"));

		ResponseEntity<String> forged = restTemplate.exchange("/api/auth/refresh", HttpMethod.POST,
				withCookie(cookie, "http://evil.example"), String.class);
		assertThat(forged.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

		ResponseEntity<String> legitimate = restTemplate.exchange("/api/auth/refresh", HttpMethod.POST,
				withCookie(cookie, null), String.class);
		assertThat(legitimate.getStatusCode()).isEqualTo(HttpStatus.OK);
	}

	@Test
	void refreshFromTheFrontendOriginAllowsCredentials() {
		String cookie = cookieToSend(registerRaw("originuser"));

		ResponseEntity<String> response = restTemplate.exchange("/api/auth/refresh", HttpMethod.POST,
				withCookie(cookie, FRONTEND_ORIGIN), String.class);

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(response.getHeaders().getAccessControlAllowOrigin()).isEqualTo(FRONTEND_ORIGIN);
		assertThat(response.getHeaders().getAccessControlAllowCredentials()).isTrue();
	}

}
