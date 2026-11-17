package com.instaklon;

import com.instaklon.events.Topics;
import com.instaklon.moderation.PendingPostSweeper;
import com.instaklon.outbox.OutboxEvent;
import com.instaklon.outbox.OutboxRepository;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Properties;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * One upload is one trace: the request's trace goes through the outbox (the relay sends later, on another thread)
 * and arrives on the post-uploaded Kafka message, where moderation-service picks it up.
 */
class TracingIntegrationTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	PostRepository postRepository;

	@Autowired
	OutboxRepository outboxRepository;

	@Autowired
	PendingPostSweeper sweeper;

	@Value("${app.moderation.stale-after}")
	Duration staleAfter;

	private String uploadWithTrace(String username, String traceId) throws Exception {
		AuthResponse author = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest(username, username + "@example.com", "password123"), AuthResponse.class).getBody();
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(author.accessToken());
		headers.setContentType(MediaType.MULTIPART_FORM_DATA);
		headers.add("traceparent", "00-" + traceId + "-b7ad6b7169203331-01");
		ByteArrayOutputStream png = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB), "png", png);
		MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
		body.add("caption", "traced");
		body.add("image", new ByteArrayResource(png.toByteArray()) {
			@Override
			public String getFilename() {
				return "p.png";
			}
		});
		ResponseEntity<PostResponse> created = restTemplate.exchange("/api/posts", HttpMethod.POST,
				new HttpEntity<>(body, headers), PostResponse.class);
		assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		return created.getBody().id().toString();
	}

	@Test
	void theTraceIdOfAnUploadRequestIsTheTraceIdOfItsPostUploadedMessage() throws Exception {
		String traceId = "0af7651916cd43dd8448eb211c80319c";
		String postId = uploadWithTrace("trace_author", traceId);

		ConsumerRecord<String, String> message = awaitPostUploaded(postId);

		var header = message.headers().lastHeader("traceparent");
		assertThat(header).as("traceparent header on post-uploaded").isNotNull();
		assertThat(new String(header.value(), StandardCharsets.UTF_8).split("-")[1]).isEqualTo(traceId);
	}

	@Test
	void aQuestionTheSweeperAsksAgainStartsANewTraceInsteadOfJoiningTheOldRequest() throws Exception {
		String traceId = "1bf7651916cd43dd8448eb211c80319d";
		String postId = uploadWithTrace("trace_sweep", traceId);
		awaitPostUploaded(postId);
		await().atMost(Duration.ofSeconds(15)).until(() -> questions(postId).stream().allMatch(e -> e.getSentAt() != null));
		Post post = postRepository.findById(Long.valueOf(postId)).orElseThrow();
		post.setModerationRequestedAt(Instant.now().minus(staleAfter.plusMinutes(1)));
		postRepository.save(post);

		sweeper.sweep();

		List<OutboxEvent> asked = questions(postId);
		assertThat(asked).hasSize(2);
		assertThat(asked.get(0).getTraceParent()).as("the first question carries the request's trace").contains(traceId);
		assertThat(asked.get(1).getTraceParent()).as("the repeat is not linked to it").isNull();
	}

	private List<OutboxEvent> questions(String postId) {
		return outboxRepository.findAll().stream()
				.filter(e -> e.getTopic().equals(Topics.POST_UPLOADED) && e.getEventKey().equals(postId))
				.sorted(Comparator.comparing(OutboxEvent::getId)).toList();
	}

	private ConsumerRecord<String, String> awaitPostUploaded(String postId) {
		Properties props = new Properties();
		props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
		props.put(ConsumerConfig.GROUP_ID_CONFIG, "tracing-" + System.nanoTime());
		props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
		props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
			consumer.subscribe(List.of(Topics.POST_UPLOADED));
			long until = System.currentTimeMillis() + 30_000;
			while (System.currentTimeMillis() < until) {
				for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(300))) {
					if (postId.equals(record.key())) {
						return record;
					}
				}
			}
		}
		throw new AssertionError("no post-uploaded message for post " + postId);
	}

}
