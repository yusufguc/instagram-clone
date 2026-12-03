package com.instaklon.identity;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.instaklon.events.Topics;
import com.instaklon.events.user.UserEvent;
import com.instaklon.outbox.OutboxEvent;
import com.instaklon.outbox.OutboxRepository;
import com.instaklon.identity.auth.AuthService;
import com.instaklon.identity.auth.dto.AuthResponse;
import com.instaklon.identity.auth.dto.RegisterRequest;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.DockerClientFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** user-events (ADR-0013): one message per user created, in the registration's transaction. The seed for existing users is step 4's. */
class UserEventsIntegrationTest extends IdentityIntegrationTestBase {

	private static final ObjectMapper JSON = new ObjectMapper();

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	OutboxRepository outboxRepository;

	@Autowired
	AuthService authService;

	@Autowired
	TransactionTemplate transactionTemplate;

	@Autowired
	JdbcTemplate jdbc;

	private List<OutboxEvent> userRows(String key) {
		return outboxRepository.findAll().stream()
				.filter(e -> e.getTopic().equals(Topics.USER_EVENTS) && e.getEventKey().equals(key)).toList();
	}

	@Test
	void registrationWritesOneUserEventKeyedByTheUserId() throws Exception {
		AuthResponse user = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("ue_ayse", "ue_ayse@example.com", "password123"), AuthResponse.class).getBody();

		List<OutboxEvent> rows = userRows(user.userId().toString());

		assertThat(rows).hasSize(1);
		assertThat(rows.get(0).getPayloadType()).isEqualTo("user");
		assertThat(JSON.readValue(rows.get(0).getPayload(), UserEvent.class)).isEqualTo(new UserEvent(user.userId(), "ue_ayse"));
	}

	@Test
	void aRolledBackRegistrationLeavesNoUserEvent() {
		assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status -> {
			authService.register(new RegisterRequest("ue_ghost", "ue_ghost@example.com", "password123"));
			throw new IllegalStateException("something later in the same transaction failed");
		})).isInstanceOf(IllegalStateException.class);

		assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE username = 'ue_ghost'", Long.class)).isZero();
		assertThat(outboxRepository.findAll()).noneMatch(e -> e.getTopic().equals(Topics.USER_EVENTS) && e.getPayload().contains("ue_ghost"));
	}

	@Test
	void theTopicIsCompacted() throws Exception {
		try (Admin admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers()))) {
			var config = admin.describeConfigs(List.of(new ConfigResource(ConfigResource.Type.TOPIC, Topics.USER_EVENTS)))
					.all().get().values().iterator().next();

			assertThat(config.get("cleanup.policy").value()).isEqualTo("compact");
		}
	}

	private List<ConsumerRecord<String, String>> readUserEvents(String key, Duration timeout) {
		Properties props = new Properties();
		props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
		props.put(ConsumerConfig.GROUP_ID_CONFIG, "user-events-it-" + System.nanoTime());
		props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
		props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		List<ConsumerRecord<String, String>> found = new ArrayList<>();
		try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
			consumer.subscribe(List.of(Topics.USER_EVENTS));
			long until = System.currentTimeMillis() + timeout.toMillis();
			while (System.currentTimeMillis() < until && found.isEmpty()) {
				for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
					if (record.key().equals(key)) {
						found.add(record);
					}
				}
			}
		}
		return found;
	}

	@Test
	void theRelayDeliversTheUserEventToTheCompactedTopicKeyedByTheUserIdWithItsLogicalType() throws Exception {
		AuthResponse user = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("ue_relay", "ue_relay@example.com", "password123"), AuthResponse.class).getBody();

		List<ConsumerRecord<String, String>> records = readUserEvents(user.userId().toString(), Duration.ofSeconds(30));

		assertThat(records).hasSize(1);
		ConsumerRecord<String, String> record = records.get(0);
		assertThat(JSON.readValue(record.value(), UserEvent.class)).isEqualTo(new UserEvent(user.userId(), "ue_relay"));
		assertThat(new String(record.headers().lastHeader("__TypeId__").value(), java.nio.charset.StandardCharsets.UTF_8))
				.as("the logical type name the other services read").isEqualTo("user");
		Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(
				() -> assertThat(userRows(user.userId().toString())).singleElement().satisfies(e -> assertThat(e.getSentAt()).isNotNull()));
	}

	@Test
	void aRegistrationWhileKafkaIsDownIsAcceptedAtOnceAndItsEventIsDeliveredWhenKafkaReturns() throws Exception {
		DockerClientFactory.instance().client().pauseContainerCmd(kafka.getContainerId()).exec();
		AuthResponse user;
		try {
			long started = System.nanoTime();
			ResponseEntity<AuthResponse> response = restTemplate.postForEntity("/api/auth/register",
					new RegisterRequest("ue_offline", "ue_offline@example.com", "password123"), AuthResponse.class);
			Duration took = Duration.ofNanos(System.nanoTime() - started);

			assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
			assertThat(took).as("a Kafka outage must not slow the request").isLessThan(Duration.ofSeconds(8));
			user = response.getBody();
			Thread.sleep(2000);
			assertThat(userRows(user.userId().toString())).singleElement()
					.satisfies(e -> assertThat(e.getSentAt()).as("waits in the outbox while Kafka is away").isNull());
		}
		finally {
			DockerClientFactory.instance().client().unpauseContainerCmd(kafka.getContainerId()).exec();
		}

		AuthResponse registered = user;
		Awaitility.await().atMost(Duration.ofSeconds(40)).untilAsserted(
				() -> assertThat(userRows(registered.userId().toString())).singleElement().satisfies(e -> assertThat(e.getSentAt()).isNotNull()));
	}

}
