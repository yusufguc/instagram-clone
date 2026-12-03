package com.instaklon.identity;

import com.instaklon.events.Topics;
import com.instaklon.events.identity.IdentityImportEnd;
import com.instaklon.events.identity.IdentityImportedLink;
import com.instaklon.events.identity.IdentityImportedToken;
import com.instaklon.events.identity.IdentityImportedUser;
import com.instaklon.identity.auth.RefreshTokenCodec;
import com.instaklon.identity.auth.dto.AuthResponse;
import com.instaklon.identity.auth.dto.LoginRequest;
import com.instaklon.identity.auth.dto.RegisterRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The receiving side of the copy from the monolith (ADR-0017 step 4a), fed with exactly the records the monolith's export
 * puts on the wire (the monolith's own test holds the other half). The tests share a database, so each starts by emptying the
 * account tables: the importer refuses a run unless {@code users} is empty, which is the thing under test.
 */
class IdentityImportIntegrationTest extends IdentityIntegrationTestBase {

	private static final String PASSWORD = "password123";

	@Autowired
	KafkaTemplate<String, Object> kafkaTemplate;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	RefreshTokenCodec codec;

	@LocalManagementPort
	int managementPort;

	private final String hash = new BCryptPasswordEncoder().encode(PASSWORD);

	@BeforeEach
	void emptyAccounts() {
		jdbc.execute("TRUNCATE users, refresh_tokens, identity_import_runs, outbox_events RESTART IDENTITY CASCADE");
	}

	private static long micros(Instant instant) {
		return instant.getEpochSecond() * 1_000_000L + instant.getNano() / 1000;
	}

	private void send(String runId, Object event) {
		try {
			kafkaTemplate.send(Topics.IDENTITY_IMPORTS, runId, event).get();
		}
		catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	private IdentityImportedUser user(String run, long id, String name) {
		return new IdentityImportedUser(run, id, name, name + "@example.com", hash, "USER", micros(Instant.parse("2026-01-01T10:00:00.123456Z")));
	}

	private IdentityImportedToken token(String run, long id, long userId, Instant rotatedAt) {
		return new IdentityImportedToken(run, id, userId, codec.newNonce(), micros(Instant.now().plus(Duration.ofDays(3))), rotatedAt != null,
				micros(Instant.now().minusSeconds(60)), rotatedAt == null ? null : micros(rotatedAt));
	}

	private String state(String runId) {
		List<String> rows = jdbc.queryForList("SELECT state FROM identity_import_runs WHERE run_id = ?", String.class, runId);
		return rows.isEmpty() ? null : rows.get(0);
	}

	private void awaitState(String runId, String expected) {
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(state(runId)).isEqualTo(expected));
	}

	/**
	 * One partition is read in order, so once a run sent after the others has been recorded, every message before it has been
	 * handled. Its users table is not empty by then, so it is REFUSED (or accepted when nothing was imported, which is also a mark).
	 */
	private void awaitConsumerCaughtUp() {
		String barrier = "barrier-" + UUID.randomUUID();
		send(barrier, new IdentityImportEnd(barrier, 0, 0, 0));
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(state(barrier)).isNotNull());
	}

	/** Users 10, 11; tokens 100 -> 101 -> 102 for user 10 (a chain refreshed twice) and 103 for user 11; the links; the marker. */
	private String sendFullRun() {
		String run = "run-" + UUID.randomUUID();
		send(run, user(run, 10, "ayse"));
		send(run, user(run, 11, "mehmet"));
		send(run, token(run, 100, 10, Instant.now().minusSeconds(5)));
		send(run, token(run, 101, 10, Instant.now().minusSeconds(2)));
		send(run, token(run, 102, 10, null));
		send(run, token(run, 103, 11, null));
		send(run, new IdentityImportedLink(run, 100L, 101L));
		send(run, new IdentityImportedLink(run, 101L, 102L));
		send(run, new IdentityImportEnd(run, 2, 4, 2));
		return run;
	}

	private ResponseEntity<AuthResponse> refresh(long tokenId) {
		String nonce = jdbc.queryForObject("SELECT nonce FROM refresh_tokens WHERE id = ?", String.class, tokenId);
		HttpHeaders headers = new HttpHeaders();
		headers.add(HttpHeaders.COOKIE, "refresh_token=" + codec.issue(tokenId, nonce));
		return restTemplate.exchange("/api/auth/refresh", HttpMethod.POST, new HttpEntity<>(headers), AuthResponse.class);
	}

	@Test
	void aWholeRunLandsWithItsIdsLinksAndCounts() {
		String run = sendFullRun();
		awaitState(run, "DONE");

		assertThat(jdbc.queryForList("SELECT id FROM users ORDER BY id", Long.class)).containsExactly(10L, 11L);
		assertThat(jdbc.queryForList("SELECT id FROM refresh_tokens ORDER BY id", Long.class)).containsExactly(100L, 101L, 102L, 103L);
		// the chain A -> B -> C kept its links, and the stored values are the ones sent
		assertThat(jdbc.queryForObject("SELECT replaced_by_id FROM refresh_tokens WHERE id = 100", Long.class)).isEqualTo(101L);
		assertThat(jdbc.queryForObject("SELECT replaced_by_id FROM refresh_tokens WHERE id = 101", Long.class)).isEqualTo(102L);
		assertThat(jdbc.queryForObject("SELECT replaced_by_id FROM refresh_tokens WHERE id = 102", Long.class)).isNull();
		assertThat(jdbc.queryForObject("SELECT rotated_at IS NULL FROM refresh_tokens WHERE id = 103", Boolean.class)).isTrue();
		Map<String, Object> row = jdbc.queryForMap("SELECT username, email, password_hash, role, created_at FROM users WHERE id = 10");
		assertThat(row).containsEntry("username", "ayse").containsEntry("email", "ayse@example.com").containsEntry("role", "USER");
		assertThat(row.get("password_hash")).isEqualTo(hash);
		assertThat(((java.sql.Timestamp) row.get("created_at")).toInstant()).isEqualTo(Instant.parse("2026-01-01T10:00:00.123456Z"));
		Map<String, Object> runRow = jdbc.queryForMap("SELECT * FROM identity_import_runs WHERE run_id = ?", run);
		assertThat(runRow).containsEntry("state", "DONE").containsEntry("expected_users", 2L).containsEntry("actual_users", 2L)
				.containsEntry("expected_tokens", 4L).containsEntry("actual_tokens", 4L).containsEntry("expected_links", 2L)
				.containsEntry("actual_links", 2L);
		assertThat(runRow.get("finished_at")).isNotNull();
	}

	@Test
	void importedUsersAreNotPublishedToUserEvents() {
		String run = sendFullRun();
		awaitState(run, "DONE");

		assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events", Long.class)).isZero();
	}

	@Test
	void aRegistrationAfterTheImportGetsAFreshIdBecauseTheSequencesMovedPastTheCopiedIds() {
		awaitState(sendFullRun(), "DONE");

		ResponseEntity<AuthResponse> registered = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("newcomer", "newcomer@example.com", PASSWORD), AuthResponse.class);

		assertThat(registered.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		assertThat(registered.getBody().userId()).isEqualTo(12L);
		// its refresh token (row id) did not collide with the copied ones either
		assertThat(jdbc.queryForObject("SELECT max(id) FROM refresh_tokens", Long.class)).isEqualTo(104L);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE event_key = '12'", Long.class)).isEqualTo(1L);
	}

	@Test
	void anEmptyRunMovesTheSequencesToOne() {
		String run = "run-" + UUID.randomUUID();
		send(run, new IdentityImportEnd(run, 0, 0, 0));
		awaitState(run, "DONE");

		assertThat(restTemplate.postForEntity("/api/auth/register", new RegisterRequest("first", "first@example.com", PASSWORD),
				AuthResponse.class).getBody().userId()).isEqualTo(1L);
	}

	@Test
	void anImportedUserSignsInWithTheOldPasswordAndACopiedCookieStillRefreshes() {
		awaitState(sendFullRun(), "DONE");

		ResponseEntity<AuthResponse> login = restTemplate.postForEntity("/api/auth/login",
				new LoginRequest("ayse@example.com", PASSWORD), AuthResponse.class);
		assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(login.getBody().userId()).isEqualTo(10L);

		// a token never rotated: the cookie the browser holds (same id, nonce and secret) rotates here
		ResponseEntity<AuthResponse> refreshed = refresh(103);
		assertThat(refreshed.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(refreshed.getBody().userId()).isEqualTo(11L);
		assertThat(refreshed.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).startsWith("refresh_token=");
		assertThat(jdbc.queryForObject("SELECT rotated_at IS NOT NULL FROM refresh_tokens WHERE id = 103", Boolean.class)).isTrue();
	}

	@Test
	void aCopiedChainStillAnswersAnOldCookieWithItsSuccessorInsideTheGracePeriod() {
		awaitState(sendFullRun(), "DONE");

		// 101 was rotated two seconds ago into 102, so its cookie is answered with 102's, and 102 itself is not rotated by that
		ResponseEntity<AuthResponse> retried = refresh(101);

		assertThat(retried.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(retried.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).startsWith("refresh_token=102.");
		assertThat(jdbc.queryForObject("SELECT rotated_at IS NULL FROM refresh_tokens WHERE id = 102", Boolean.class)).isTrue();
	}

	@Test
	void aRunIsRefusedWhenUsersAlreadyExistAndNothingOfItIsWritten() {
		restTemplate.postForEntity("/api/auth/register", new RegisterRequest("local", "local@example.com", PASSWORD), AuthResponse.class);

		String run = sendFullRun();
		awaitState(run, "REFUSED");
		awaitConsumerCaughtUp();

		assertThat(jdbc.queryForList("SELECT username FROM users", String.class)).containsExactly("local");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE id >= 100", Long.class)).isZero();
		assertThat(state(run)).as("the end marker does not turn a refused run into anything else").isEqualTo("REFUSED");
		assertThat(jdbc.queryForObject("SELECT detail FROM identity_import_runs WHERE run_id = ?", String.class, run)).contains("not empty");
	}

	@Test
	void aSecondRunAfterADoneOneIsRefusedBecauseTheTableIsNoLongerEmpty() {
		awaitState(sendFullRun(), "DONE");

		String again = "run-" + UUID.randomUUID();
		send(again, user(again, 20, "late"));
		send(again, new IdentityImportEnd(again, 1, 0, 0));

		awaitState(again, "REFUSED");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE id = 20", Long.class)).isZero();
	}

	@Test
	void everyMessageDeliveredTwiceStillLeavesOneRowEach() {
		String run = "run-" + UUID.randomUUID();
		for (int round = 0; round < 2; round++) {
			send(run, user(run, 10, "ayse"));
			send(run, token(run, 100, 10, null));
			send(run, token(run, 101, 10, null));
			send(run, new IdentityImportedLink(run, 100L, 101L));
		}
		send(run, new IdentityImportEnd(run, 1, 2, 1));
		awaitState(run, "DONE");
		// the whole run again after it is done
		send(run, user(run, 10, "ayse"));
		send(run, new IdentityImportEnd(run, 1, 2, 1));
		awaitConsumerCaughtUp();

		assertThat(jdbc.queryForObject("SELECT count(*) FROM users", Long.class)).isEqualTo(1L);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens", Long.class)).isEqualTo(2L);
		assertThat(state(run)).isEqualTo("DONE");
	}

	@Test
	void aCountThatDoesNotMatchWhatIsInTheTablesIsRecordedAsAMismatch() {
		String run = "run-" + UUID.randomUUID();
		send(run, user(run, 10, "ayse"));
		send(run, token(run, 100, 10, null));
		send(run, new IdentityImportEnd(run, 1, 2, 0));
		awaitState(run, "MISMATCH");

		Map<String, Object> row = jdbc.queryForMap("SELECT * FROM identity_import_runs WHERE run_id = ?", run);
		assertThat(row).containsEntry("expected_tokens", 2L).containsEntry("actual_tokens", 1L);
		assertThat((String) row.get("detail")).contains("2").contains("1");
	}

	@Test
	void aRunCutInTwoContinuesWhereItStopped() {
		// what a restart in the middle looks like to the database: the run is RUNNING and some rows are there
		String run = "run-" + UUID.randomUUID();
		send(run, user(run, 10, "ayse"));
		awaitState(run, "RUNNING");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM users", Long.class)).isEqualTo(1L);

		send(run, user(run, 11, "mehmet"));
		send(run, token(run, 100, 10, null));
		send(run, new IdentityImportEnd(run, 2, 1, 0));

		awaitState(run, "DONE");
	}

	@Test
	void theManagementEndpointShowsTheLastRuns() {
		String run = sendFullRun();
		awaitState(run, "DONE");

		String body = restTemplate.getForObject("http://localhost:" + managementPort + "/actuator/identityimport", String.class);

		assertThat(body).contains(run).contains("\"state\":\"DONE\"").contains("\"expectedUsers\":2").contains("\"actualTokens\":4");
		assertThat(restTemplate.getForEntity("/actuator/identityimport", String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void theThingThatIsLoggedForAnImportedUserNeverContainsItsHash() {
		assertThat(user("r", 1, "x").toString()).doesNotContain("$2").doesNotContain(hash);
		assertThat(new ArrayList<>(List.of(user("r", 1, "x"))).toString()).doesNotContain(hash);
	}

}
