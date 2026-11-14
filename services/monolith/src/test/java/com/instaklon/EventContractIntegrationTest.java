package com.instaklon;

import com.instaklon.events.EventTypes;
import com.instaklon.events.Topics;
import com.instaklon.events.post.PostUploadedEvent;
import com.instaklon.outbox.OutboxEvent;
import com.instaklon.outbox.OutboxPublisher;
import com.instaklon.outbox.OutboxRelay;
import com.instaklon.outbox.OutboxRepository;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Events are stored and sent under logical type names from {@link EventTypes}, never Java class names, and what an
 * older version left behind (outbox rows, Kafka messages) with class names is still understood.
 */
class EventContractIntegrationTest extends IntegrationTestBase {

	private static final String LEGACY_POST_UPLOADED = "com.instaklon.post.event.PostUploadedEvent";
	private static final String TYPE_HEADER = "__TypeId__";

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	PostRepository postRepository;

	@Autowired
	OutboxRepository outboxRepository;

	@Autowired
	OutboxPublisher outboxPublisher;

	@Autowired
	OutboxRelay outboxRelay;

	@Autowired
	JdbcTemplate jdbc;

	private AuthResponse register(String username) {
		return restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest(username, username + "@example.com", "password123"), AuthResponse.class).getBody();
	}

	private ResponseEntity<PostResponse> upload(AuthResponse who, String caption) throws IOException {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(who.accessToken());
		headers.setContentType(MediaType.MULTIPART_FORM_DATA);
		MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
		body.add("caption", caption);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB), "png", out);
		body.add("image", new ByteArrayResource(out.toByteArray()) {
			@Override
			public String getFilename() {
				return "p.png";
			}
		});
		return restTemplate.exchange("/api/posts", HttpMethod.POST, new HttpEntity<>(body, headers), PostResponse.class);
	}

	private OutboxEvent outboxRowFor(String topic, Long postId) {
		return outboxRepository.findAll().stream()
				.filter(e -> e.getTopic().equals(topic) && e.getEventKey().equals(postId.toString())).findFirst().orElseThrow();
	}

	private Properties consumerProps() {
		Properties props = new Properties();
		props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
		props.put(ConsumerConfig.GROUP_ID_CONFIG, "contract-" + System.nanoTime());
		props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
		props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		return props;
	}

	/** The raw record on a topic with the given key, as Kafka holds it. */
	private ConsumerRecord<String, String> rawRecord(String topic, String key) {
		try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(consumerProps())) {
			consumer.subscribe(List.of(topic));
			long until = System.currentTimeMillis() + 20_000;
			while (System.currentTimeMillis() < until) {
				for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
					if (key.equals(record.key())) {
						return record;
					}
				}
			}
		}
		throw new AssertionError("no record with key " + key + " on " + topic);
	}

	private String typeHeader(ConsumerRecord<String, String> record) {
		Header header = record.headers().lastHeader(TYPE_HEADER);
		assertThat(header).as("type header").isNotNull();
		return new String(header.value(), StandardCharsets.UTF_8);
	}

	@Test
	void aPublishedEventIsStoredUnderItsLogicalNameNotAClassName() {
		outboxPublisher.publish("contract-store", "k1", new PostUploadedEvent(1L, 2L, "m/1"));

		OutboxEvent row = outboxRepository.findAll().stream().filter(e -> e.getTopic().equals("contract-store")).findFirst().orElseThrow();
		assertThat(row.getPayloadType()).isEqualTo("post-uploaded");
	}

	@Test
	void publishingAnUnregisteredClassIsRejectedAndNothingIsStored() {
		assertThatThrownBy(() -> outboxPublisher.publish("contract-unregistered", "k", "just a string"))
				.isInstanceOf(IllegalArgumentException.class);

		assertThat(outboxRepository.findAll().stream().filter(e -> e.getTopic().equals("contract-unregistered"))).isEmpty();
	}

	@Test
	void anEventSetAsideForAnUnknownTypeNameIsNotRetried() {
		OutboxEvent unknown = outboxRepository.save(OutboxEvent.builder().topic("contract-unknown").eventKey("u")
				.payloadType("no-such-event").payload("{}").build());

		Awaitility.await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
				assertThat(outboxRepository.findById(unknown.getId()).orElseThrow().getFailedAt()).isNotNull());
		assertThat(outboxRepository.findById(unknown.getId()).orElseThrow().getSentAt()).isNull();
	}

	@Test
	void theRelaySendsTheLogicalNameInTheKafkaTypeHeader() {
		outboxPublisher.publish("contract-header", "k-header", new PostUploadedEvent(5L, 6L, "m/5"));

		ConsumerRecord<String, String> record = rawRecord("contract-header", "k-header");

		assertThat(typeHeader(record)).isEqualTo("post-uploaded");
		assertThat(record.value()).contains("\"postId\":5").contains("\"authorId\":6").contains("\"mediaKey\":\"m/5\"");
	}

	@Test
	void aRowLeftByAnOlderVersionWithAClassNameIsStillDeliveredUnderTheLogicalName() {
		OutboxEvent legacy = outboxRepository.save(OutboxEvent.builder().topic("contract-legacy-row").eventKey("k-legacy")
				.payloadType(LEGACY_POST_UPLOADED).payload("{\"postId\":9}").build());

		Awaitility.await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
				assertThat(outboxRepository.findById(legacy.getId()).orElseThrow().getSentAt()).isNotNull());

		assertThat(outboxRepository.findById(legacy.getId()).orElseThrow().getFailedAt()).isNull();
		assertThat(typeHeader(rawRecord("contract-legacy-row", "k-legacy"))).isEqualTo("post-uploaded");
	}

	@Test
	void theMigrationRewritesKnownClassNamesAndLeavesEverythingElseAlone() throws IOException {
		Instant sent = Instant.now(); // already sent or set aside, so the relay leaves these rows alone
		OutboxEvent post = outboxRepository.save(OutboxEvent.builder().topic("contract-migration").eventKey("a")
				.payloadType(LEGACY_POST_UPLOADED).payload("{\"postId\":1}").sentAt(sent).build());
		OutboxEvent notification = outboxRepository.save(OutboxEvent.builder().topic("contract-migration").eventKey("b")
				.payloadType("com.instaklon.notification.event.NotificationEvent").payload("{}").failedAt(sent).failure("x").build());
		OutboxEvent other = outboxRepository.save(OutboxEvent.builder().topic("contract-migration").eventKey("c")
				.payloadType("java.lang.String").payload("\"s\"").failedAt(sent).failure("x").build());
		OutboxEvent already = outboxRepository.save(OutboxEvent.builder().topic("contract-migration").eventKey("d")
				.payloadType("post-uploaded").payload("{}").sentAt(sent).build());

		jdbc.execute(new String(new ClassPathResource("db/migration/V18__outbox_logical_event_types.sql").getInputStream().readAllBytes()));

		assertThat(outboxRepository.findById(post.getId()).orElseThrow().getPayloadType()).isEqualTo("post-uploaded");
		assertThat(outboxRepository.findById(notification.getId()).orElseThrow().getPayloadType()).isEqualTo("notification");
		assertThat(outboxRepository.findById(other.getId()).orElseThrow().getPayloadType()).isEqualTo("java.lang.String");
		assertThat(outboxRepository.findById(already.getId()).orElseThrow().getPayloadType()).isEqualTo("post-uploaded");
	}

	@Test
	void anUploadPublishesTheAuthorAndTheMediaKeyOfThePost() throws Exception {
		AuthResponse author = register("contract_author");
		ResponseEntity<PostResponse> response = upload(author, "with fields");
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		Long postId = response.getBody().id();
		Post post = postRepository.findById(postId).orElseThrow();

		OutboxEvent row = outboxRowFor(Topics.POST_UPLOADED, postId);

		PostUploadedEvent event = new com.fasterxml.jackson.databind.ObjectMapper().readValue(row.getPayload(), PostUploadedEvent.class);
		assertThat(event.postId()).isEqualTo(postId);
		assertThat(event.authorId()).isEqualTo(author.userId()).isEqualTo(post.getUserId());
		assertThat(event.mediaKey()).isNotBlank().isEqualTo(post.getMediaKey());
	}

	@Test
	void theModerationConsumerStillHandlesAMessageWhoseHeaderIsTheOldClassName() throws Exception {
		AuthResponse author = register("contract_legacy_author");
		Long postId;
		outboxRelay.stop(); // keep the real event back, so the only message the consumer sees is the one sent below
		try {
			postId = upload(author, "legacy header").getBody().id();
			assertThat(postRepository.findById(postId).orElseThrow().getStatus()).isEqualTo(PostStatus.PENDING);

			Properties props = new Properties();
			props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
			props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
			props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
			try (KafkaProducer<String, String> producer = new KafkaProducer<>(props)) {
				ProducerRecord<String, String> record = new ProducerRecord<>(Topics.POST_UPLOADED, postId.toString(),
						"{\"postId\":" + postId + "}");
				record.headers().add(TYPE_HEADER, LEGACY_POST_UPLOADED.getBytes(StandardCharsets.UTF_8));
				producer.send(record).get();
			}

			Awaitility.await().atMost(Duration.ofSeconds(40)).untilAsserted(() ->
					assertThat(postRepository.findById(postId).orElseThrow().getStatus()).isNotEqualTo(PostStatus.PENDING));
		}
		finally {
			jdbc.update("delete from outbox_events where topic = ? and sent_at is null", Topics.POST_UPLOADED);
			outboxRelay.start();
		}
	}

}
