package com.instaklon.identity;

import com.instaklon.identity.auth.RefreshToken;
import com.instaklon.identity.auth.RefreshTokenRepository;
import com.instaklon.identity.auth.dto.AuthResponse;
import com.instaklon.identity.auth.dto.LoginRequest;
import com.instaklon.identity.auth.dto.RegisterRequest;
import com.instaklon.identity.security.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Refresh tokens rotate, and the answer to a refresh can be lost on the way to the browser. For a short while
 * the old token is therefore answered again with the very same new token (so the retry signs nobody out),
 * and never again after that, after a logout, or once the new token is gone.
 */
class RefreshTokenGraceIntegrationTest extends IdentityIntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	RefreshTokenRepository refreshTokens;

	@Autowired
	JwtService jwt;

	@Value("${jwt.refresh-grace-ms}")
	long graceMs;

	private String register(String username) {
		ResponseEntity<String> response = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest(username, username + "@example.com", "password123"), String.class);
		return cookieOf(response);
	}

	private static String cookieOf(ResponseEntity<?> response) {
		String setCookie = response.getHeaders().get(HttpHeaders.SET_COOKIE).stream()
				.filter(c -> c.startsWith("refresh_token=")).findFirst().orElseThrow();
		return setCookie.substring(0, setCookie.indexOf(';'));
	}

	private ResponseEntity<AuthResponse> refresh(String cookie) {
		HttpHeaders headers = new HttpHeaders();
		headers.add(HttpHeaders.COOKIE, cookie);
		return restTemplate.exchange("/api/auth/refresh", HttpMethod.POST, new HttpEntity<>(headers), AuthResponse.class);
	}

	private ResponseEntity<String> logout(String cookie) {
		HttpHeaders headers = new HttpHeaders();
		headers.add(HttpHeaders.COOKIE, cookie);
		return restTemplate.exchange("/api/auth/logout", HttpMethod.POST, new HttpEntity<>(headers), String.class);
	}

	private static String valueOf(String cookie) {
		return cookie.substring("refresh_token=".length());
	}

	private RefreshToken row(String cookie) {
		String token = valueOf(cookie);
		return refreshTokens.findById(Long.valueOf(token.substring(0, token.indexOf('.')))).orElseThrow();
	}

	private void rotatedAgo(String cookie, Duration ago) {
		RefreshToken token = row(cookie);
		token.setRotatedAt(Instant.now().minus(ago));
		refreshTokens.save(token);
	}

	@Test
	void aLostRefreshResponseCanBeRetriedWithTheSameCookieAndGetsTheSameNewOne() {
		String c1 = register("gr1");
		ResponseEntity<AuthResponse> first = refresh(c1);
		String c2 = cookieOf(first); // imagine this response never reached the browser

		ResponseEntity<AuthResponse> retry = refresh(c1);

		assertThat(retry.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(cookieOf(retry)).as("the retry is handed the token already issued, not a second one").isEqualTo(c2);
		assertThat(jwt.verify(retry.getBody().accessToken()).userId()).as("the retry also gets a working access token")
				.isEqualTo(retry.getBody().userId());
		// and the session carries on from the new token
		assertThat(refresh(c2).getStatusCode()).isEqualTo(HttpStatus.OK);
	}

	@Test
	void theWindowEndsWhereConfigured() {
		String c1 = register("gr2");
		refresh(c1);

		rotatedAgo(c1, Duration.ofMillis(graceMs - 5000));
		assertThat(refresh(c1).getStatusCode()).as("just inside the window").isEqualTo(HttpStatus.OK);

		rotatedAgo(c1, Duration.ofMillis(graceMs + 5000));
		ResponseEntity<AuthResponse> late = restTemplate.exchange("/api/auth/refresh", HttpMethod.POST,
				cookieEntity(c1), AuthResponse.class);
		assertThat(late.getStatusCode()).as("just outside it").isEqualTo(HttpStatus.UNAUTHORIZED);
		assertThat(late.getHeaders().get(HttpHeaders.SET_COOKIE)).as("a stale cookie must not clear the browser's").isNull();
	}

	private HttpEntity<Void> cookieEntity(String cookie) {
		HttpHeaders headers = new HttpHeaders();
		headers.add(HttpHeaders.COOKIE, cookie);
		return new HttpEntity<>(headers);
	}

	@Test
	void twoRequestsWithTheSameTokenAtOnceBothSucceedAndShareOneNewToken() throws Exception {
		String c1 = register("gr3");
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			CountDownLatch go = new CountDownLatch(1);
			Callable<ResponseEntity<AuthResponse>> task = () -> {
				go.await();
				return refresh(c1);
			};
			Future<ResponseEntity<AuthResponse>> a = pool.submit(task);
			Future<ResponseEntity<AuthResponse>> b = pool.submit(task);
			go.countDown();

			ResponseEntity<AuthResponse> first = a.get();
			ResponseEntity<AuthResponse> second = b.get();

			assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
			assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
			assertThat(cookieOf(first)).isEqualTo(cookieOf(second));
			long live = refreshTokens.findAll().stream()
					.filter(t -> t.getUser().getId().equals(first.getBody().userId()) && !t.isRevoked()).count();
			assertThat(live).as("one live token for the user, not two children of the same parent").isEqualTo(1);
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void loggingOutEndsTheWholeChainSoTheGraceCannotBringTheSessionBack() {
		String c1 = register("gr4");
		String c2 = cookieOf(refresh(c1));

		logout(c2);

		assertThat(refresh(c2).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
		assertThat(refresh(c1).getStatusCode()).as("inside the window, but the session is over").isEqualTo(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void loggingOutWithAnOldCookieAlsoEndsItsNewerOne() {
		String c1 = register("gr5");
		String c2 = cookieOf(refresh(c1)); // the browser never got c2 and still holds c1

		logout(c1);

		assertThat(refresh(c1).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
		assertThat(refresh(c2).getStatusCode()).as("the successor nobody holds must not outlive the logout").isEqualTo(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void aTokenThatWasLoggedOutGetsNoGrace() {
		register("gr6");
		ResponseEntity<AuthResponse> login = restTemplate.postForEntity("/api/auth/login",
				new LoginRequest("gr6@example.com", "password123"), AuthResponse.class);
		String c1 = cookieOf(login);

		logout(c1);

		assertThat(refresh(c1).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void anExpiredTokenIsRefusedEvenInsideTheWindow() {
		String c1 = register("gr7");
		String c2 = cookieOf(refresh(c1));

		RefreshToken successor = row(c2);
		successor.setExpiresAt(Instant.now().minusSeconds(1));
		refreshTokens.save(successor);
		assertThat(refresh(c1).getStatusCode()).as("the successor has expired").isEqualTo(HttpStatus.UNAUTHORIZED);

		String d1 = register("gr7b");
		refresh(d1);
		RefreshToken old = row(d1);
		old.setExpiresAt(Instant.now().minusSeconds(1));
		refreshTokens.save(old);
		assertThat(refresh(d1).getStatusCode()).as("the old token itself has expired").isEqualTo(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void theGraceDoesNotApplyOnceTheNewTokenHasBeenUsedAndRotatedAgain() {
		String c1 = register("gr8");
		String c2 = cookieOf(refresh(c1));
		String c3 = cookieOf(refresh(c2)); // c2 was received and used: the chain moved on

		assertThat(refresh(c1).getStatusCode()).as("c1's successor c2 is itself spent").isEqualTo(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void anUnknownOrMalformedCookieIsUnauthorizedAndAGraceReplyKeepsTheCookieAttributes() {
		assertThat(refresh("refresh_token=not-a-real-token").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
		assertThat(refresh("refresh_token=").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

		String c1 = register("gr9");
		refresh(c1);
		ResponseEntity<AuthResponse> retry = refresh(c1);
		String setCookie = retry.getHeaders().get(HttpHeaders.SET_COOKIE).stream().filter(c -> c.startsWith("refresh_token=")).findFirst().orElseThrow();
		assertThat(setCookie).contains("HttpOnly").contains("SameSite=Strict").contains("Path=/api/auth").contains("Max-Age=");
	}

	@Test
	void aRotatedTokenReplayedAfterTheWindowEndsTheWholeSession() {
		String c1 = register("gr10");
		String c2 = cookieOf(refresh(c1));
		String c3 = cookieOf(refresh(c2)); // the legitimate holder moved on

		rotatedAgo(c1, Duration.ofMillis(graceMs + 5000));
		assertThat(refresh(c1).getStatusCode()).as("a thief replays the old token").isEqualTo(HttpStatus.UNAUTHORIZED);

		assertThat(refresh(c3).getStatusCode()).as("the live token is revoked too").isEqualTo(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void aReplayInsideTheWindowOfASpentTokenEndsTheSessionSoAThiefTwoStepsAheadGainsNothing() {
		String c1 = register("gr11");
		String c2 = cookieOf(refresh(c1));
		String c3 = cookieOf(refresh(c2)); // a thief rotated c1 to c2 to c3, all inside the window

		assertThat(refresh(c1).getStatusCode()).as("the victim still holds c1").isEqualTo(HttpStatus.UNAUTHORIZED);

		assertThat(refresh(c3).getStatusCode()).as("the thief's live token goes with the chain").isEqualTo(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void replayingARotatedTokenLeavesOtherSessionsOfTheUserAlone() {
		String c1 = register("gr12");
		ResponseEntity<AuthResponse> login = restTemplate.postForEntity("/api/auth/login",
				new LoginRequest("gr12@example.com", "password123"), AuthResponse.class);
		String other = cookieOf(login);
		refresh(c1);

		rotatedAgo(c1, Duration.ofMillis(graceMs + 5000));
		refresh(c1);

		assertThat(refresh(other).getStatusCode()).as("another device's session is a different chain").isEqualTo(HttpStatus.OK);
	}

}
