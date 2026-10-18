package com.instaklon;

import com.instaklon.user.RefreshToken;
import com.instaklon.user.RefreshTokenCleaner;
import com.instaklon.user.RefreshTokenRepository;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A copy of the refresh-token table must not be enough to take over a session: the token is built from the row
 * and a secret only the server has, so nothing in the table is (or hashes to) a working token. And rows that can
 * no longer matter are cleaned away.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@ActiveProfiles("test")
class RefreshTokenStorageIntegrationTest {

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

	@Autowired
	RefreshTokenRepository refreshTokens;

	@Autowired
	RefreshTokenCleaner cleaner;

	@Autowired
	JdbcTemplate jdbc;

	private String register(String username) {
		ResponseEntity<AuthResponse> response = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest(username, username + "@example.com", "password123"), AuthResponse.class);
		return cookieOf(response);
	}

	private static String cookieOf(ResponseEntity<?> response) {
		String setCookie = response.getHeaders().get(HttpHeaders.SET_COOKIE).stream()
				.filter(c -> c.startsWith("refresh_token=")).findFirst().orElseThrow();
		return setCookie.substring("refresh_token=".length(), setCookie.indexOf(';'));
	}

	private HttpStatus refreshStatus(String token) {
		HttpHeaders headers = new HttpHeaders();
		headers.add(HttpHeaders.COOKIE, "refresh_token=" + token);
		return (HttpStatus) restTemplate.exchange("/api/auth/refresh", HttpMethod.POST, new HttpEntity<>(headers), String.class)
				.getStatusCode();
	}

	private ResponseEntity<AuthResponse> refresh(String token) {
		HttpHeaders headers = new HttpHeaders();
		headers.add(HttpHeaders.COOKIE, "refresh_token=" + token);
		return restTemplate.exchange("/api/auth/refresh", HttpMethod.POST, new HttpEntity<>(headers), AuthResponse.class);
	}

	private RefreshToken rowOf(String token) {
		return refreshTokens.findById(Long.valueOf(token.substring(0, token.indexOf('.')))).orElseThrow();
	}

	@Test
	void nothingInTheTableIsATokenOrHashesToOne() throws Exception {
		String token = register("st1");
		RefreshToken row = rowOf(token);
		String proof = token.substring(token.indexOf('.') + 1);
		MessageDigest sha = MessageDigest.getInstance("SHA-256");

		for (Map<String, Object> columns : jdbc.queryForList("select * from refresh_tokens where id = ?", row.getId())) {
			for (Object value : columns.values()) {
				assertThat(String.valueOf(value)).as("a column holding the token or its proof").doesNotContain(token).doesNotContain(proof);
			}
		}
		// everything a copy of the table offers, dressed up as a token, is refused
		String nonce = row.getNonce();
		List<String> attempts = List.of(
				row.getId() + "." + nonce,
				row.getId() + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(sha.digest(nonce.getBytes(StandardCharsets.UTF_8))),
				row.getId() + "." + HexFormat.of().formatHex(sha.digest(nonce.getBytes(StandardCharsets.UTF_8))),
				nonce);
		for (String attempt : attempts) {
			assertThat(refreshStatus(attempt)).as("table data posing as a token: " + attempt).isEqualTo(HttpStatus.UNAUTHORIZED);
		}
		assertThat(refreshStatus(token)).as("the real token still works").isEqualTo(HttpStatus.OK);
	}

	@Test
	void aTamperedOrSwappedProofIsRefused() {
		String a = register("st2a");
		String b = register("st2b");
		String idA = a.substring(0, a.indexOf('.'));
		String proofB = b.substring(b.indexOf('.') + 1);
		String proofA = a.substring(a.indexOf('.') + 1);

		assertThat(refreshStatus(idA + "." + proofB)).as("row A with B's proof").isEqualTo(HttpStatus.UNAUTHORIZED);
		String flipped = proofA.substring(0, proofA.length() - 1) + (proofA.endsWith("A") ? "B" : "A");
		assertThat(refreshStatus(idA + "." + flipped)).isEqualTo(HttpStatus.UNAUTHORIZED);
		assertThat(refreshStatus((Long.parseLong(idA) + 1000) + "." + proofA)).as("a row that is not there").isEqualTo(HttpStatus.UNAUTHORIZED);
		assertThat(refreshStatus(a)).isEqualTo(HttpStatus.OK);
	}

	@Test
	void malformedCookiesAreUnauthorizedNotErrors() {
		for (String junk : List.of("550e8400-e29b-41d4-a716-446655440000", "abc.def", "0.x", "-1.x", "99999999999999999999.x",
				"1.", ".x", "1.short", "x".repeat(300))) {
			assertThat(refreshStatus(junk)).as("cookie: " + junk).isEqualTo(HttpStatus.UNAUTHORIZED);
		}
	}

	@Test
	void everyTokenGetsItsOwnNonceAndRotationKeepsWorking() {
		String t1 = register("st4");
		String t2 = cookieOf(refresh(t1));
		String t3 = cookieOf(refresh(t2));

		assertThat(List.of(rowOf(t1).getNonce(), rowOf(t2).getNonce(), rowOf(t3).getNonce())).doesNotHaveDuplicates();
		assertThat(List.of(t1, t2, t3)).doesNotHaveDuplicates();
		assertThat(refreshStatus(t3)).isEqualTo(HttpStatus.OK);
	}

	// ---- cleaning up ----

	private RefreshToken tokenRow(String token) {
		return rowOf(token);
	}

	@Test
	void cleanupRemovesTokensThatCanNoLongerMatterAndNothingElse() {
		String longGone = register("st5a");
		String justExpired = register("st5b");
		String rotatedLongAgo = register("st5c");
		String rotatedJustNow = register("st5d");
		String live = register("st5e");
		String loggedOutLongAgo = register("st5f");
		String rotatedLongAgoSuccessor = cookieOf(refresh(rotatedLongAgo));
		cookieOf(refresh(rotatedJustNow));

		setExpires(longGone, Instant.now().minus(Duration.ofDays(3)));
		setExpires(justExpired, Instant.now().minus(Duration.ofHours(1)));
		RefreshToken old = tokenRow(rotatedLongAgo);
		old.setRotatedAt(Instant.now().minus(Duration.ofDays(3)));
		refreshTokens.save(old);
		RefreshToken out = tokenRow(loggedOutLongAgo);
		out.setRevoked(true);
		out.setExpiresAt(Instant.now().minus(Duration.ofDays(3)));
		refreshTokens.save(out);

		cleaner.cleanup();

		assertThat(refreshTokens.findById(tokenRow0(longGone))).as("expired days ago").isEmpty();
		assertThat(refreshTokens.findById(tokenRow0(loggedOutLongAgo))).as("logged out, expired days ago").isEmpty();
		assertThat(refreshTokens.findById(tokenRow0(rotatedLongAgo))).as("rotated days ago: no grace left").isEmpty();
		assertThat(refreshTokens.findById(tokenRow0(justExpired))).as("expired an hour ago: kept for a day").isPresent();
		assertThat(refreshTokens.findById(tokenRow0(rotatedJustNow))).as("rotated just now: may still be retried").isPresent();
		assertThat(refreshTokens.findById(tokenRow0(live))).isPresent();
		assertThat(refreshStatus(live)).isEqualTo(HttpStatus.OK);
		assertThat(refreshStatus(rotatedLongAgoSuccessor)).as("the live successor of a deleted token survives").isEqualTo(HttpStatus.OK);
	}

	@Test
	void cleanupCopesWithAChainWhereBothEndsAreOld() {
		String t1 = register("st6");
		String t2 = cookieOf(refresh(t1));
		cookieOf(refresh(t2));
		for (String t : List.of(t1, t2)) {
			RefreshToken row = tokenRow(t);
			row.setRotatedAt(Instant.now().minus(Duration.ofDays(5)));
			refreshTokens.save(row);
		}

		cleaner.cleanup(); // t1 points at t2: deleting both in one go must not trip the foreign key

		assertThat(refreshTokens.findById(tokenRow0(t1))).isEmpty();
		assertThat(refreshTokens.findById(tokenRow0(t2))).isEmpty();
	}

	private Long tokenRow0(String token) {
		return Long.valueOf(token.substring(0, token.indexOf('.')));
	}

	private void setExpires(String token, Instant at) {
		RefreshToken row = tokenRow(token);
		row.setExpiresAt(at);
		refreshTokens.save(row);
	}

}
