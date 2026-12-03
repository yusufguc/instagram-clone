package com.instaklon;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.instaklon.events.Topics;
import com.instaklon.identitymove.AuthFreeze;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.config.TopicConfig;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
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
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The export of accounts and refresh tokens to identity-imports (ADR-0017 step 4a): refused unless the auth freeze is on, and
 * then one run in order: users by id, tokens by id without their successor, the links, the end marker with the counts.
 * Reads the topic with a plain consumer, so what is asserted is what is on the wire.
 */
class IdentityExportIntegrationTest extends IntegrationTestBase {

	private static final ObjectMapper JSON = new ObjectMapper();

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	JdbcTemplate jdbc;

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

	private static String unique() {
		return "exp" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
	}

	private ResponseEntity<String> registerRaw(String name) {
		return restTemplate.postForEntity("/api/auth/register", new RegisterRequest(name, name + "@example.com", "password123"), String.class);
	}

	private static String cookieOf(ResponseEntity<?> response) {
		String setCookie = response.getHeaders().get(HttpHeaders.SET_COOKIE).stream().filter(c -> c.startsWith("refresh_token="))
				.findFirst().orElseThrow();
		return setCookie.substring(0, setCookie.indexOf(';'));
	}

	private ResponseEntity<String> refresh(String cookie) {
		HttpHeaders headers = new HttpHeaders();
		headers.add(HttpHeaders.COOKIE, cookie);
		return restTemplate.exchange("/api/auth/refresh", HttpMethod.POST, new HttpEntity<>(headers), String.class);
	}

	private void freezeAuth() {
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.APPLICATION_JSON);
		restTemplate.exchange(management("/actuator/authfreeze"), HttpMethod.POST, new HttpEntity<>(Map.of("frozen", true), headers), Map.class);
	}

	private record Exported(HttpStatus getStatusCode, JsonNode getBody) {
	}

	private Exported export() throws Exception {
		ResponseEntity<String> response = restTemplate.exchange(management("/actuator/identityexport"), HttpMethod.POST, HttpEntity.EMPTY, String.class);
		return new Exported(HttpStatus.valueOf(response.getStatusCode().value()), JSON.readTree(response.getBody()));
	}

	private long endOffset(Admin admin) throws Exception {
		TopicPartition partition = new TopicPartition(Topics.IDENTITY_IMPORTS, 0);
		return admin.listOffsets(Map.of(partition, OffsetSpec.latest())).all().get().get(partition).offset();
	}

	private record Message(String type, JsonNode body) {
	}

	/** Everything in the topic for one run, in the order it was written. */
	private List<Message> readRun(String runId) {
		Map<String, Object> config = Map.of(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
				ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID(), ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
				ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
				ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		List<Message> messages = new ArrayList<>();
		try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config)) {
			consumer.subscribe(List.of(Topics.IDENTITY_IMPORTS));
			long deadline = System.currentTimeMillis() + 30_000;
			while (System.currentTimeMillis() < deadline) {
				for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
					if (!runId.equals(record.key())) {
						continue;
					}
					Header type = record.headers().lastHeader("__TypeId__");
					try {
						messages.add(new Message(new String(type.value()), JSON.readTree(record.value())));
					}
					catch (Exception e) {
						throw new IllegalStateException(e);
					}
					if ("identity-import-end".equals(messages.get(messages.size() - 1).type())) {
						return messages;
					}
				}
			}
		}
		throw new AssertionError("no end marker for run " + runId + " within 30 s, got " + messages.size() + " messages");
	}

	@Test
	void refusesWhileNotFrozenAndSendsNothing() throws Exception {
		try (Admin admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers()))) {
			registerRaw(unique());
			long before = endOffsetOrZero(admin);

			Exported response = export();

			assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
			assertThat(response.getBody().get("error").asText()).contains("freeze");
			assertThat(endOffsetOrZero(admin)).isEqualTo(before);
		}
	}

	private long endOffsetOrZero(Admin admin) throws Exception {
		try {
			return endOffset(admin);
		}
		catch (java.util.concurrent.ExecutionException e) {
			return 0;
		}
	}

	@Test
	void aMonolithWithNoAccountsExportsOneEndMarkerWithZeroCounts() throws Exception {
		// A fresh clone: nothing to copy, and identity-service must still get a run it can finish (its gate opens on a DONE run).
		// The database is shared with other tests, so no row is deleted (archived notifications point at users): the exporter only
		// sends users with a password hash and the tokens of those users, so taking the hashes away for the length of the export
		// leaves it with no accounts, and they are put back afterwards.
		List<Map<String, Object>> hashes = jdbc.queryForList("SELECT id, password_hash FROM users WHERE password_hash IS NOT NULL");
		jdbc.update("UPDATE users SET password_hash = NULL WHERE password_hash IS NOT NULL");
		try {
			freezeAuth();
			Exported response = export();

			assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
			assertThat(response.getBody().get("users").asLong()).isZero();
			assertThat(response.getBody().get("refreshTokens").asLong()).isZero();
			assertThat(response.getBody().get("links").asLong()).isZero();
			List<Message> run = readRun(response.getBody().get("runId").asText());
			assertThat(run).extracting(Message::type).containsExactly("identity-import-end");
			assertThat(run.get(0).body().get("users").asLong()).isZero();
		}
		finally {
			for (Map<String, Object> row : hashes) {
				jdbc.update("UPDATE users SET password_hash = ? WHERE id = ?", row.get("password_hash"), row.get("id"));
			}
		}
	}

	@Test
	void sendsUsersThenTokensThenLinksThenTheEndMarkerWithTheCounts() throws Exception {
		// two sessions, one of them refreshed twice (A -> B -> C), and an account the monolith only knows from user-events
		String name = unique();
		ResponseEntity<String> registered = registerRaw(name);
		String cookieA = cookieOf(registered);
		ResponseEntity<String> second = refresh(cookieA);
		String cookieB = cookieOf(second);
		ResponseEntity<String> third = refresh(cookieB);
		assertThat(third.getStatusCode()).isEqualTo(HttpStatus.OK);
		registerRaw(unique());
		long coreOnlyId = 7_000_000_000L + (System.nanoTime() % 1_000_000L);
		jdbc.update("INSERT INTO users (id, username, is_private, role, created_at) VALUES (?, ?, false, 'USER', now())", coreOnlyId, unique());

		freezeAuth();
		Exported response = export();

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
		String runId = response.getBody().get("runId").asText();
		assertThat(response.getBody().get("topic").asText()).isEqualTo("identity-imports");
		List<Message> run = readRun(runId);

		long users = jdbc.queryForObject("SELECT count(*) FROM users WHERE password_hash IS NOT NULL", Long.class);
		long tokens = jdbc.queryForObject("SELECT count(*) FROM refresh_tokens", Long.class);
		long links = jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE replaced_by_id IS NOT NULL", Long.class);
		assertThat(response.getBody().get("users").asLong()).isEqualTo(users);
		assertThat(response.getBody().get("refreshTokens").asLong()).isEqualTo(tokens);
		assertThat(response.getBody().get("links").asLong()).isEqualTo(links);

		// the order: users, tokens, links, then the marker, each kind by id
		List<String> kinds = run.stream().map(Message::type).toList();
		assertThat(kinds).hasSize((int) (users + tokens + links + 1));
		assertThat(kinds.subList(0, (int) users)).containsOnly("identity-imported-user");
		assertThat(kinds.subList((int) users, (int) (users + tokens))).containsOnly("identity-imported-token");
		assertThat(kinds.subList((int) (users + tokens), (int) (users + tokens + links))).containsOnly("identity-imported-link");
		assertThat(kinds.get(kinds.size() - 1)).isEqualTo("identity-import-end");
		for (String kind : List.of("identity-imported-user", "identity-imported-token")) {
			List<Long> ids = run.stream().filter(m -> m.type().equals(kind)).map(m -> m.body().get("id").asLong()).toList();
			assertThat(ids).isSorted();
		}
		List<Long> linkSources = run.stream().filter(m -> m.type().equals("identity-imported-link")).map(m -> m.body().get("tokenId").asLong()).toList();
		assertThat(linkSources).isSorted();
		assertThat(run.get(run.size() - 1).body().get("users").asLong()).isEqualTo(users);
		assertThat(run.get(run.size() - 1).body().get("tokens").asLong()).isEqualTo(tokens);
		assertThat(run.get(run.size() - 1).body().get("links").asLong()).isEqualTo(links);

		// the account without credentials is not exported; the others carry the stored values
		assertThat(run.stream().filter(m -> m.type().equals("identity-imported-user")).map(m -> m.body().get("id").asLong()))
				.doesNotContain(coreOnlyId);
		Map<String, Object> row = jdbc.queryForMap("SELECT id, email, password_hash, role, created_at FROM users WHERE username = ?", name);
		JsonNode sent = run.stream().filter(m -> m.type().equals("identity-imported-user") && m.body().get("username").asText().equals(name))
				.findFirst().orElseThrow().body();
		assertThat(sent.get("id").asLong()).isEqualTo(((Number) row.get("id")).longValue());
		assertThat(sent.get("email").asText()).isEqualTo(row.get("email"));
		assertThat(sent.get("passwordHash").asText()).isEqualTo(row.get("password_hash")).startsWith("$2");
		assertThat(sent.get("role").asText()).isEqualTo("USER");
		assertThat(sent.get("createdAtMicros").asLong()).isEqualTo(micros((Timestamp) row.get("created_at")));
		assertThat(run.stream().noneMatch(m -> m.type().equals("identity-imported-token") && m.body().has("replacedById"))).isTrue();

		// the chain A -> B -> C: every token row is there, and the links point forward
		long userId = ((Number) row.get("id")).longValue();
		List<Map<String, Object>> chain = jdbc.queryForList("SELECT id, nonce, replaced_by_id, rotated_at, revoked FROM refresh_tokens WHERE user_id = ? ORDER BY id", userId);
		assertThat(chain).hasSize(3);
		long a = ((Number) chain.get(0).get("id")).longValue();
		long b = ((Number) chain.get(1).get("id")).longValue();
		long c = ((Number) chain.get(2).get("id")).longValue();
		assertThat(chain.get(0).get("replaced_by_id")).isEqualTo(b);
		assertThat(chain.get(1).get("replaced_by_id")).isEqualTo(c);
		Map<Long, Long> sentLinks = new java.util.HashMap<>();
		run.stream().filter(m -> m.type().equals("identity-imported-link"))
				.forEach(m -> sentLinks.put(m.body().get("tokenId").asLong(), m.body().get("replacedById").asLong()));
		assertThat(sentLinks).containsEntry(a, b).containsEntry(b, c).doesNotContainKey(c);
		JsonNode tokenA = run.stream().filter(m -> m.type().equals("identity-imported-token") && m.body().get("id").asLong() == a)
				.findFirst().orElseThrow().body();
		assertThat(tokenA.get("userId").asLong()).isEqualTo(userId);
		assertThat(tokenA.get("nonce").asText()).isEqualTo(chain.get(0).get("nonce"));
		assertThat(tokenA.get("rotatedAtMicros").asLong()).isEqualTo(micros((Timestamp) chain.get(0).get("rotated_at")));
		JsonNode tokenC = run.stream().filter(m -> m.type().equals("identity-imported-token") && m.body().get("id").asLong() == c)
				.findFirst().orElseThrow().body();
		assertThat(tokenC.get("rotatedAtMicros").isNull()).isTrue();
	}

	private static long micros(Timestamp timestamp) {
		Instant instant = timestamp.toInstant();
		return instant.getEpochSecond() * 1_000_000L + instant.getNano() / 1000;
	}

	@Test
	void theTopicIsOnePartitionWithAShortRetention() throws Exception {
		try (Admin admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers()))) {
			TopicDescription description = admin.describeTopics(List.of(Topics.IDENTITY_IMPORTS)).allTopicNames().get().get(Topics.IDENTITY_IMPORTS);
			assertThat(description.partitions()).hasSize(1);
			var config = admin.describeConfigs(List.of(new ConfigResource(ConfigResource.Type.TOPIC, Topics.IDENTITY_IMPORTS))).all().get().values()
					.iterator().next();
			assertThat(config.get(TopicConfig.RETENTION_MS_CONFIG).value()).isEqualTo("3600000");
			assertThat(config.get(TopicConfig.CLEANUP_POLICY_CONFIG).value()).isEqualTo("delete");
		}
	}

}
