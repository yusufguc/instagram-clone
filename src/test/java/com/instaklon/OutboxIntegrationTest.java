package com.instaklon;

import com.instaklon.notification.NotificationType;
import com.instaklon.notification.dto.NotificationResponse;
import com.instaklon.outbox.OutboxEvent;
import com.instaklon.outbox.OutboxPublisher;
import com.instaklon.outbox.OutboxRelay;
import com.instaklon.outbox.OutboxRepository;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostService;
import com.instaklon.post.PostStatus;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.post.event.PostUploadedEvent;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Events leave through an outbox: written to Postgres in the same transaction as the change that causes
 * them, delivered to Kafka afterwards by a relay. So a Kafka outage neither slows nor fails a request,
 * and nothing is lost: what was waiting goes out when Kafka is back.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@ActiveProfiles("test")
class OutboxIntegrationTest {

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
	PostRepository postRepository;

	@Autowired
	OutboxRepository outboxRepository;

	@Autowired
	OutboxPublisher outboxPublisher;

	@Autowired
	OutboxRelay outboxRelay;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	org.springframework.jdbc.core.JdbcTemplate jdbc;

	private AuthResponse register(String username) {
		return restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest(username, username + "@example.com", "password123"), AuthResponse.class).getBody();
	}

	private HttpHeaders headers(AuthResponse who) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(who.accessToken());
		return headers;
	}

	private byte[] tinyPng() throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB), "png", out);
		return out.toByteArray();
	}

	private ResponseEntity<PostResponse> upload(AuthResponse who, String caption) throws IOException {
		HttpHeaders headers = headers(who);
		headers.setContentType(MediaType.MULTIPART_FORM_DATA);
		MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
		body.add("caption", caption);
		byte[] png = tinyPng();
		body.add("image", new ByteArrayResource(png) {
			@Override
			public String getFilename() {
				return "p.png";
			}
		});
		return restTemplate.exchange("/api/posts", HttpMethod.POST, new HttpEntity<>(body, headers), PostResponse.class);
	}

	private PostStatus statusOf(Long postId) {
		return postRepository.findById(postId).orElseThrow().getStatus();
	}

	private List<OutboxEvent> eventsFor(String topic) {
		return outboxRepository.findAll().stream().filter(e -> e.getTopic().equals(topic)).toList();
	}

	private void pauseKafka() {
		DockerClientFactory.instance().client().pauseContainerCmd(kafka.getContainerId()).exec();
	}

	private void resumeKafka() {
		DockerClientFactory.instance().client().unpauseContainerCmd(kafka.getContainerId()).exec();
	}

	private List<NotificationResponse> notifications(AuthResponse who) {
		return Arrays.asList(restTemplate.exchange("/api/notifications", HttpMethod.GET, new HttpEntity<>(headers(who)),
				NotificationResponse[].class).getBody());
	}

	@Test
	void anUploadWhileKafkaIsDownIsAcceptedAtOnceAndGetsModeratedWhenKafkaReturns() throws Exception {
		AuthResponse author = register("ob1_author");
		pauseKafka();
		Long postId;
		try {
			long started = System.nanoTime();
			ResponseEntity<PostResponse> response = upload(author, "while kafka is away");
			Duration took = Duration.ofNanos(System.nanoTime() - started);

			assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
			assertThat(took).as("a Kafka outage must not slow the request").isLessThan(Duration.ofSeconds(8));
			postId = response.getBody().id();
			assertThat(response.getBody().status()).isEqualTo(PostStatus.PENDING);

			List<OutboxEvent> waiting = eventsFor(PostService.POST_UPLOADED_TOPIC).stream()
					.filter(e -> e.getEventKey().equals(postId.toString())).toList();
			assertThat(waiting).hasSize(1);
			assertThat(waiting.get(0).getSentAt()).as("not delivered while Kafka is away").isNull();
			Thread.sleep(3000);
			assertThat(statusOf(postId)).isEqualTo(PostStatus.PENDING);
		}
		finally {
			resumeKafka();
		}

		Awaitility.await().atMost(Duration.ofSeconds(40)).untilAsserted(() -> assertThat(statusOf(postId)).isEqualTo(PostStatus.PUBLISHED));
		assertThat(eventsFor(PostService.POST_UPLOADED_TOPIC).stream().filter(e -> e.getEventKey().equals(postId.toString())))
				.hasSize(1).allSatisfy(e -> assertThat(e.getSentAt()).isNotNull());
	}

	@Test
	void aLikeWhileKafkaIsDownStillWorksAndItsNotificationArrivesLater() {
		AuthResponse author = register("ob2_author");
		AuthResponse fan = register("ob2_fan");
		Post post = postRepository.save(Post.builder().userId(author.userId()).caption("likeable").status(PostStatus.PUBLISHED).build());
		pauseKafka();
		try {
			long started = System.nanoTime();
			ResponseEntity<String> like = restTemplate.exchange("/api/posts/" + post.getId() + "/like", HttpMethod.POST,
					new HttpEntity<>(headers(fan)), String.class);

			assertThat(like.getStatusCode()).isEqualTo(HttpStatus.OK);
			assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(8));
			assertThat(notifications(author)).isEmpty();
		}
		finally {
			resumeKafka();
		}

		Awaitility.await().atMost(Duration.ofSeconds(40)).untilAsserted(() ->
				assertThat(notifications(author)).anyMatch(n -> n.type() == NotificationType.LIKE));
	}

	@Test
	void anEventIsWrittenInTheCallersTransactionSoARollbackLeavesNothingBehind() {
		TransactionTemplate tx = new TransactionTemplate(transactionManager);

		tx.executeWithoutResult(status -> {
			outboxPublisher.publish("outbox-atomic", "rolled-back", new PostUploadedEvent(1L));
			status.setRollbackOnly();
		});
		assertThat(eventsFor("outbox-atomic")).isEmpty();

		tx.executeWithoutResult(status -> outboxPublisher.publish("outbox-atomic", "committed", new PostUploadedEvent(2L)));
		assertThat(eventsFor("outbox-atomic")).hasSize(1);
		assertThat(eventsFor("outbox-atomic").get(0).getEventKey()).isEqualTo("committed");
	}

	@Test
	void eachEventIsDeliveredExactlyOnceEvenWithSeveralRelaysRunningAtTheSameTime() throws Exception {
		String topic = "outbox-once";
		for (int i = 0; i < 60; i++) {
			outboxPublisher.publish(topic, "k" + i, new PostUploadedEvent((long) i));
		}

		ExecutorService pool = Executors.newFixedThreadPool(3);
		try {
			CountDownLatch go = new CountDownLatch(1);
			List<Future<?>> runs = new ArrayList<>();
			for (int r = 0; r < 3; r++) {
				runs.add(pool.submit(() -> {
					go.await();
					for (int i = 0; i < 6; i++) {
						outboxRelay.deliverBatch();
					}
					return null;
				}));
			}
			go.countDown();
			for (Future<?> run : runs) {
				run.get();
			}
		}
		finally {
			pool.shutdownNow();
		}
		Awaitility.await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
				assertThat(eventsFor(topic)).hasSize(60).allSatisfy(e -> assertThat(e.getSentAt()).isNotNull()));

		Properties props = new Properties();
		props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
		props.put(ConsumerConfig.GROUP_ID_CONFIG, "outbox-once-" + System.nanoTime());
		props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
		props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		Map<String, Integer> seen = new HashMap<>();
		try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
			consumer.subscribe(List.of(topic));
			long until = System.currentTimeMillis() + 15_000;
			int quietPolls = 0;
			while (System.currentTimeMillis() < until && (seen.size() < 60 || quietPolls < 3)) {
				var records = consumer.poll(Duration.ofMillis(500));
				quietPolls = records.isEmpty() ? quietPolls + 1 : 0;
				for (ConsumerRecord<String, String> record : records) {
					seen.merge(record.key(), 1, Integer::sum);
				}
			}
		}
		assertThat(seen).hasSize(60);
		assertThat(seen.values()).as("no event delivered twice").allMatch(count -> count == 1);
	}

	@Test
	void aReplayedUploadEventNeverReopensAPostThatWasAlreadyDecided() {
		AuthResponse author = register("ob5_author");
		Post rejected = postRepository.save(Post.builder().userId(author.userId()).caption("r").status(PostStatus.REJECTED).mediaKey("m/r").build());
		Post flagged = postRepository.save(Post.builder().userId(author.userId()).caption("f").status(PostStatus.FLAGGED).mediaKey("m/f").build());
		Post published = postRepository.save(Post.builder().userId(author.userId()).caption("p").status(PostStatus.PUBLISHED).mediaKey("m/p").build());
		for (Post post : List.of(rejected, flagged, published)) {
			outboxPublisher.publish(PostService.POST_UPLOADED_TOPIC, post.getId().toString(), new PostUploadedEvent(post.getId()));
		}

		Set<Long> ids = new HashSet<>(List.of(rejected.getId(), flagged.getId(), published.getId()));
		Awaitility.await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
				assertThat(eventsFor(PostService.POST_UPLOADED_TOPIC).stream().filter(e -> ids.contains(Long.valueOf(e.getEventKey()))))
						.hasSize(3).allSatisfy(e -> assertThat(e.getSentAt()).isNotNull()));
		// give the consumer time to act on them, then check nothing was overwritten
		Awaitility.await().during(Duration.ofSeconds(4)).atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
			assertThat(statusOf(rejected.getId())).isEqualTo(PostStatus.REJECTED);
			assertThat(statusOf(flagged.getId())).isEqualTo(PostStatus.FLAGGED);
			assertThat(statusOf(published.getId())).isEqualTo(PostStatus.PUBLISHED);
		});
	}

	@Test
	void anEventThatCanNeverBeSentIsSetAsideInsteadOfBlockingEverythingBehindIt() {
		String topic = "outbox-poison";
		OutboxEvent poison = outboxRepository.save(OutboxEvent.builder().topic(topic).eventKey("poison")
				.payloadType("java.lang.String").payload("\"nobody may rebuild this\"").build());
		OutboxEvent garbled = outboxRepository.save(OutboxEvent.builder().topic(topic).eventKey("garbled")
				.payloadType(PostUploadedEvent.class.getName()).payload("{ not json").build());
		OutboxEvent good = outboxRepository.save(OutboxEvent.builder().topic(topic).eventKey("good")
				.payloadType(PostUploadedEvent.class.getName()).payload("{\"postId\":7}").build());

		Awaitility.await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
				assertThat(outboxRepository.findById(good.getId()).orElseThrow().getSentAt()).isNotNull());

		OutboxEvent poisonNow = outboxRepository.findById(poison.getId()).orElseThrow();
		OutboxEvent garbledNow = outboxRepository.findById(garbled.getId()).orElseThrow();
		assertThat(poisonNow.getSentAt()).isNull();
		assertThat(poisonNow.getFailedAt()).as("set aside, not retried forever").isNotNull();
		assertThat(poisonNow.getFailure()).contains("refusing");
		assertThat(garbledNow.getSentAt()).isNull();
		assertThat(garbledNow.getFailedAt()).isNotNull();

		// a further round neither retries them nor trips over them
		assertThat(outboxRelay.deliverBatch()).isZero();
		assertThat(outboxRepository.findById(poison.getId()).orElseThrow().getFailedAt()).isEqualTo(poisonNow.getFailedAt());
	}

	@Test
	void anOutageStopsTheRoundAtTheFirstFailureAndNothingIsSetAsideForIt() throws Exception {
		AuthResponse author = register("ob7_author");
		pauseKafka();
		try {
			ResponseEntity<PostResponse> first = upload(author, "queued one");
			ResponseEntity<PostResponse> second = upload(author, "queued two");
			Thread.sleep(2500); // a few relay rounds go by with Kafka unreachable
			for (ResponseEntity<PostResponse> response : List.of(first, second)) {
				OutboxEvent event = eventsFor(PostService.POST_UPLOADED_TOPIC).stream()
						.filter(e -> e.getEventKey().equals(response.getBody().id().toString())).findFirst().orElseThrow();
				assertThat(event.getSentAt()).isNull();
				assertThat(event.getFailedAt()).as("an outage is not the event's fault").isNull();
			}
		}
		finally {
			resumeKafka();
		}
		Awaitility.await().atMost(Duration.ofSeconds(40)).untilAsserted(() ->
				assertThat(eventsFor(PostService.POST_UPLOADED_TOPIC).stream().filter(e -> e.getSentAt() == null && e.getFailedAt() == null)).isEmpty());
	}

	@Test
	void cleanupRemovesOnlyEventsThatWereSentLongAgo() {
		String topic = "outbox-cleanup";
		java.time.Instant now = java.time.Instant.now();
		OutboxEvent old = outboxRepository.save(OutboxEvent.builder().topic(topic).eventKey("old").payloadType(PostUploadedEvent.class.getName())
				.payload("{\"postId\":1}").sentAt(now.minus(Duration.ofDays(2))).build());
		OutboxEvent recent = outboxRepository.save(OutboxEvent.builder().topic(topic).eventKey("recent").payloadType(PostUploadedEvent.class.getName())
				.payload("{\"postId\":2}").sentAt(now.minus(Duration.ofHours(1))).build());
		OutboxEvent failed = outboxRepository.save(OutboxEvent.builder().topic(topic).eventKey("failed").payloadType("java.lang.String")
				.payload("\"x\"").failedAt(now.minus(Duration.ofDays(5))).failure("kept for inspection").build());

		outboxRelay.deleteOldSent();

		assertThat(outboxRepository.findById(old.getId())).as("sent two days ago").isEmpty();
		assertThat(outboxRepository.findById(recent.getId())).as("sent an hour ago").isPresent();
		assertThat(outboxRepository.findById(failed.getId())).as("set-aside events stay for someone to look at").isPresent();
	}

	@Test
	void theBackfillQueuesAnEventForEveryPostThatIsStillPendingAndNoOtherPost() throws IOException {
		AuthResponse author = register("ob8_author");
		Post pending = postRepository.save(Post.builder().userId(author.userId()).caption("stuck").status(PostStatus.PENDING).mediaKey("m/s").build());
		Post published = postRepository.save(Post.builder().userId(author.userId()).caption("fine").status(PostStatus.PUBLISHED).mediaKey("m/f").build());
		Post rejected = postRepository.save(Post.builder().userId(author.userId()).caption("no").status(PostStatus.REJECTED).mediaKey("m/n").build());
		Post flagged = postRepository.save(Post.builder().userId(author.userId()).caption("wait").status(PostStatus.FLAGGED).mediaKey("m/w").build());
		long before = eventsFor(PostService.POST_UPLOADED_TOPIC).stream().filter(e -> e.getEventKey().equals(pending.getId().toString())).count();

		String sql = new String(new org.springframework.core.io.ClassPathResource("db/migration/V13__backfill_outbox_for_pending_posts.sql")
				.getInputStream().readAllBytes());
		jdbc.execute(sql);

		List<OutboxEvent> events = eventsFor(PostService.POST_UPLOADED_TOPIC);
		assertThat(events.stream().filter(e -> e.getEventKey().equals(pending.getId().toString())).count()).isEqualTo(before + 1);
		assertThat(events.stream().filter(e -> e.getEventKey().equals(published.getId().toString()))).isEmpty();
		assertThat(events.stream().filter(e -> e.getEventKey().equals(rejected.getId().toString()))).isEmpty();
		assertThat(events.stream().filter(e -> e.getEventKey().equals(flagged.getId().toString()))).as("awaiting an admin, not the model").isEmpty();
		OutboxEvent queued = events.stream().filter(e -> e.getEventKey().equals(pending.getId().toString())).reduce((a, b) -> b).orElseThrow();
		assertThat(queued.getPayloadType()).isEqualTo(PostUploadedEvent.class.getName());
		assertThat(queued.getPayload()).isEqualTo("{\"postId\":" + pending.getId() + "}");
		assertThat(queued.getFailedAt()).isNull();
	}

}
