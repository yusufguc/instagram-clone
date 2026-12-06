package com.instaklon.identity;

import com.instaklon.identity.auth.dto.AuthResponse;
import com.instaklon.identity.auth.dto.LoginRequest;
import com.instaklon.identity.auth.dto.RegisterRequest;
import com.instaklon.identity.security.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The monolith's auth API, answered by identity-service: the same statuses, bodies and cookie, so that step 4 can switch the
 * gateway without the frontend noticing (ports of AuthIntegrationTest, plus the error bodies and what else is denied here).
 */
class AuthApiIntegrationTest extends IdentityIntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	JwtService jwt;

	@Autowired
	JdbcTemplate jdbc;

	private ResponseEntity<String> registerRaw(String username) {
		return restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest(username, username + "@example.com", "password123"), String.class);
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

	private HttpEntity<Void> withCookie(String cookie) {
		HttpHeaders headers = new HttpHeaders();
		headers.add(HttpHeaders.COOKIE, cookie);
		return new HttpEntity<>(headers);
	}

	@Test
	void registerAnswers201WithTheThreeFieldsAndLoginAnswers200WithWorkingTokens() {
		ResponseEntity<AuthResponse> registered = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("authuser", "auth@example.com", "password123"), AuthResponse.class);
		assertThat(registered.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		assertThat(registered.getBody().username()).isEqualTo("authuser");
		assertThat(jwt.verify(registered.getBody().accessToken()).userId()).isEqualTo(registered.getBody().userId());

		ResponseEntity<AuthResponse> login = restTemplate.postForEntity("/api/auth/login",
				new LoginRequest("auth@example.com", "password123"), AuthResponse.class);
		assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(login.getBody().userId()).isEqualTo(registered.getBody().userId());
		assertThat(login.getBody().username()).isEqualTo("authuser");
		assertThat(jwt.verify(login.getBody().accessToken()).email()).isEqualTo("auth@example.com");
	}

	@Test
	void theBodyHasExactlyAccessTokenUserIdAndUsername() throws Exception {
		ResponseEntity<String> response = registerRaw("bodyshape");

		assertThat(response.getBody()).contains("\"accessToken\":\"", "\"userId\":", "\"username\":\"bodyshape\"")
				.doesNotContain("refreshToken");
		assertThat(com.fasterxml.jackson.databind.json.JsonMapper.builder().build().readTree(response.getBody()).size())
				.isEqualTo(3);
	}

	@Test
	void theRefreshTokenIsAnHttpOnlyCookieOfTheMonolithsShape() {
		ResponseEntity<String> response = registerRaw("cookieuser");

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		assertThat(refreshSetCookie(response))
				.startsWith("refresh_token=")
				.contains("HttpOnly")
				.contains("SameSite=Strict")
				.contains("Path=/api/auth")
				.contains("Max-Age=604800")
				.doesNotContain("Secure");
	}

	@Test
	void aDuplicateEmailIs409WithTheMonolithsBody() {
		registerRaw("dupemail");

		ResponseEntity<String> second = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("dupemail2", "dupemail@example.com", "password123"), String.class);

		assertThat(second.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
		assertThat(second.getBody()).isEqualTo("{\"error\":\"email already registered: dupemail@example.com\"}");
	}

	// Unlike the monolith (an unhandled constraint violation, 500), a taken username is a 409 like a taken email.
	@Test
	void aTakenUsernameIs409WithTheSameBodyShapeAsATakenEmail() {
		registerRaw("dupname");

		ResponseEntity<String> second = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("dupname", "dupname-other@example.com", "password123"), String.class);

		assertThat(second.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
		assertThat(second.getBody()).isEqualTo("{\"error\":\"username already taken: dupname\"}");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email = 'dupname-other@example.com'", Long.class)).isZero();
	}

	@Test
	void twoRegistrationsOfTheSameUsernameAtOnceGiveOneCreatedAndOneConflictAndNothingLeftBehind() throws Exception {
		java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
		try {
			java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
			java.util.List<java.util.concurrent.Future<ResponseEntity<String>>> results = new java.util.ArrayList<>();
			for (int i = 0; i < 2; i++) {
				String email = "race" + i + "@example.com";
				results.add(pool.submit(() -> {
					go.await();
					return restTemplate.postForEntity("/api/auth/register", new RegisterRequest("racing", email, "password123"), String.class);
				}));
			}
			go.countDown();
			java.util.List<Integer> statuses = new java.util.ArrayList<>();
			for (var result : results) {
				statuses.add(result.get().getStatusCode().value());
			}

			assertThat(statuses).containsExactlyInAnyOrder(201, 409);
			assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE username = 'racing'", Long.class)).isEqualTo(1);
			assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE topic = 'user-events' AND payload LIKE '%racing%'", Long.class))
					.isEqualTo(1);
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void validationErrorsAre400WithAMapOfFieldToMessage() throws Exception {
		ResponseEntity<String> response = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("ab", "not-an-email", "short"), String.class);

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
		// The messages follow the JVM's locale, as in the monolith; the fields are what the frontend reads.
		var mapper = com.fasterxml.jackson.databind.json.JsonMapper.builder().build();
		assertThat(mapper.readValue(response.getBody(), java.util.Map.class).keySet()).containsExactlyInAnyOrder("username", "email", "password");

		ResponseEntity<String> blank = restTemplate.postForEntity("/api/auth/login", new LoginRequest("", ""), String.class);
		assertThat(blank.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
		assertThat(mapper.readValue(blank.getBody(), java.util.Map.class).keySet()).containsExactlyInAnyOrder("email", "password");
	}

	@Test
	void aUsernameMustBeThreeToThirtyLettersDigitsDotsAndUnderscores() {
		for (String bad : new String[] { "has space", "<b>x</b>", "ab", "a".repeat(31), "semi;colon", "dash-ed", "ünicode" }) {
			ResponseEntity<String> response = restTemplate.postForEntity("/api/auth/register",
					new RegisterRequest(bad, "pattern@example.com", "password123"), String.class);
			assertThat(response.getStatusCode()).as("username %s", bad).isEqualTo(HttpStatus.BAD_REQUEST);
			assertThat(response.getBody()).as("username %s", bad).contains("\"username\":\"must be 3 to 30 characters");
		}
		assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email = 'pattern@example.com'", Long.class)).isZero();

		for (String good : new String[] { "pat", "Pat.Tern_9", "a".repeat(30) }) {
			ResponseEntity<String> response = restTemplate.postForEntity("/api/auth/register",
					new RegisterRequest(good, "pattern-" + good.length() + good.hashCode() + "@example.com", "password123"), String.class);
			assertThat(response.getStatusCode()).as("username %s", good).isEqualTo(HttpStatus.CREATED);
		}
	}

	@Test
	void aUsernameDifferingOnlyInCaseIsTaken() {
		registerRaw("Case.Name");

		ResponseEntity<String> second = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("CASE.name", "case-other@example.com", "password123"), String.class);

		assertThat(second.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
		assertThat(second.getBody()).isEqualTo("{\"error\":\"username already taken: CASE.name\"}");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email = 'case-other@example.com'", Long.class)).isZero();
	}

	@Test
	void anEmailDifferingOnlyInCaseIsTakenAndLoginIgnoresCase() {
		restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("mixedmail", "Mixed.Mail@Example.com", "password123"), String.class);
		assertThat(jdbc.queryForObject("SELECT email FROM users WHERE username = 'mixedmail'", String.class))
				.as("stored in one form").isEqualTo("mixed.mail@example.com");

		ResponseEntity<String> second = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("mixedmail2", "MIXED.MAIL@example.com", "password123"), String.class);
		assertThat(second.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
		assertThat(second.getBody()).isEqualTo("{\"error\":\"email already registered: mixed.mail@example.com\"}");

		ResponseEntity<AuthResponse> login = restTemplate.postForEntity("/api/auth/login",
				new LoginRequest("MIXED.mail@EXAMPLE.com", "password123"), AuthResponse.class);
		assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(login.getBody().username()).isEqualTo("mixedmail");
	}

	@Test
	void aWrongPasswordOrUnknownEmailIs401WithOneBodyForBoth() {
		registerRaw("wrongpw");

		ResponseEntity<String> wrong = restTemplate.postForEntity("/api/auth/login",
				new LoginRequest("wrongpw@example.com", "not-the-password"), String.class);
		ResponseEntity<String> unknown = restTemplate.postForEntity("/api/auth/login",
				new LoginRequest("nobody-at-all@example.com", "password123"), String.class);

		assertThat(wrong.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
		assertThat(wrong.getBody()).isEqualTo("{\"error\":\"invalid credentials\"}");
		assertThat(unknown.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
		assertThat(unknown.getBody()).isEqualTo(wrong.getBody());
	}

	@Test
	void refreshRotatesTheCookieAndAnImmediateRetryWithTheOldOneGetsTheSameNewOne() {
		String firstCookie = cookieToSend(registerRaw("rotateuser"));

		ResponseEntity<AuthResponse> refreshed = restTemplate.exchange("/api/auth/refresh", HttpMethod.POST,
				withCookie(firstCookie), AuthResponse.class);
		assertThat(refreshed.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(jwt.verify(refreshed.getBody().accessToken()).userId()).isEqualTo(refreshed.getBody().userId());
		String secondCookie = cookieToSend(refreshed);
		assertThat(secondCookie).isNotEqualTo(firstCookie);

		ResponseEntity<AuthResponse> retried = restTemplate.exchange("/api/auth/refresh", HttpMethod.POST,
				withCookie(firstCookie), AuthResponse.class);
		assertThat(retried.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(cookieToSend(retried)).isEqualTo(secondCookie);
	}

	@Test
	void refreshWithoutACookieIsUnauthorizedAndLeavesTheCookieAlone() {
		ResponseEntity<String> response = restTemplate.exchange("/api/auth/refresh", HttpMethod.POST, HttpEntity.EMPTY, String.class);

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
		assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).isNull();
	}

	@Test
	void logoutRevokesTheRefreshTokenAndClearsTheCookie() {
		String cookie = cookieToSend(registerRaw("logoutuser"));

		ResponseEntity<String> logout = restTemplate.exchange("/api/auth/logout", HttpMethod.POST, withCookie(cookie), String.class);
		assertThat(logout.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
		assertThat(refreshSetCookie(logout)).contains("Max-Age=0", "Path=/api/auth");

		assertThat(restTemplate.exchange("/api/auth/refresh", HttpMethod.POST, withCookie(cookie), String.class).getStatusCode())
				.isEqualTo(HttpStatus.UNAUTHORIZED);
		assertThat(restTemplate.exchange("/api/auth/logout", HttpMethod.POST, HttpEntity.EMPTY, String.class).getStatusCode())
				.isEqualTo(HttpStatus.NO_CONTENT);
	}

	@Test
	void theKeySetIsPublicAndCacheable() {
		ResponseEntity<String> response = restTemplate.getForEntity("/.well-known/jwks.json", String.class);

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
		assertThat(response.getHeaders().getCacheControl()).contains("max-age=300").contains("public");
		assertThat(response.getBody()).contains("\"keys\"").doesNotContain("\"d\":").doesNotContain("\"p\":").doesNotContain("\"q\":");
	}

	@Test
	void everythingElseOnThePublicPortIsDenied() {
		String[] paths = { "/api/users/me", "/api/users/1", "/api/posts", "/actuator/health", "/actuator/prometheus",
				"/swagger-ui.html", "/api/admin/anything", "/", "/anything" };
		for (String path : paths) {
			ResponseEntity<String> response = restTemplate.getForEntity(path, String.class);
			assertThat(response.getStatusCode().is4xxClientError()).as("GET " + path).isTrue();
			assertThat(response.getStatusCode()).as("GET " + path + " needs a login that does not exist here").isEqualTo(HttpStatus.UNAUTHORIZED);
		}
	}

}
