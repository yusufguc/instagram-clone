package com.instaklon;

import com.instaklon.events.Topics;
import com.instaklon.events.moderation.ModerationVerdict;
import com.instaklon.events.moderation.PostModeratedEvent;
import org.springframework.kafka.core.KafkaTemplate;
import com.instaklon.moderation.PendingPostSweeper;
import com.instaklon.outbox.OutboxEvent;
import com.instaklon.outbox.OutboxRelay;
import com.instaklon.outbox.OutboxRepository;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostService;
import com.instaklon.post.PostStatus;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * A post whose moderation message was given up (the model was down) stays PENDING forever unless something asks
 * again. The sweeper does, for posts that have waited long enough, a limited number of times, and not while the
 * original event is still waiting in the outbox.
 */
class PendingPostSweeperIntegrationTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	PostRepository postRepository;

	@Autowired
	OutboxRepository outboxRepository;

	@Autowired
	OutboxRelay outboxRelay;

	@Autowired
	PendingPostSweeper sweeper;

	@Autowired
	KafkaTemplate<String, Object> kafkaTemplate;

	@Value("${app.moderation.stale-after}")
	Duration staleAfter;

	@Value("${app.moderation.max-attempts}")
	int maxAttempts;

	private AuthResponse register(String username) {
		return restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest(username, username + "@example.com", "password123"), AuthResponse.class).getBody();
	}

	private byte[] tinyPng() throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB), "png", out);
		return out.toByteArray();
	}

	/** A real post (with its image in object storage) that has been through moderation: the verdict is delivered as moderation-service would. */
	private Long publishedPost(String username) throws IOException {
		AuthResponse author = register(username);
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(author.accessToken());
		headers.setContentType(MediaType.MULTIPART_FORM_DATA);
		MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
		body.add("caption", "sweeper test");
		byte[] png = tinyPng();
		body.add("image", new ByteArrayResource(png) {
			@Override
			public String getFilename() {
				return "t.png";
			}
		});
		Long id = restTemplate.exchange("/api/posts", HttpMethod.POST, new HttpEntity<>(body, headers), PostResponse.class)
				.getBody().id();
		sendVerdict(id);
		await().atMost(Duration.ofSeconds(15)).untilAsserted(
				() -> assertThat(postRepository.findById(id).orElseThrow().getStatus()).isEqualTo(PostStatus.PUBLISHED));
		// the upload's own question has reached Kafka, so the sweeper has no reason to hold back
		await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(outboxRepository.findAll().stream()
				.filter(e -> e.getTopic().equals(Topics.POST_UPLOADED) && e.getEventKey().equals(id.toString())))
				.isNotEmpty().allSatisfy(e -> assertThat(e.getSentAt()).isNotNull()));
		return id;
	}

	private void sendVerdict(Long id) {
		kafkaTemplate.send(Topics.POST_MODERATED, id.toString(), new PostModeratedEvent(id, ModerationVerdict.SAFE, 0.01));
	}

	/** Puts a post into the state a lost message leaves behind. */
	private void leaveAs(Long id, PostStatus status, Duration askedAgo, int attempts) {
		Post post = postRepository.findById(id).orElseThrow();
		post.setStatus(status);
		post.setModerationRequestedAt(Instant.now().minus(askedAgo));
		post.setModerationAttempts(attempts);
		postRepository.save(post);
	}

	private long questionsAbout(Long id) {
		return outboxRepository.findAll().stream()
				.filter(e -> e.getTopic().equals(Topics.POST_UPLOADED) && e.getEventKey().equals(id.toString())).count();
	}

	private Duration longAgo() {
		return staleAfter.plusMinutes(1);
	}

	@Test
	void aPostStuckPendingIsAskedAboutAgainAndGetsModeratedWhenTheAnswerArrives() throws IOException {
		Long id = publishedPost("sw_stuck");
		leaveAs(id, PostStatus.PENDING, longAgo(), 0);
		Instant before = Instant.now();
		long questionsBefore = questionsAbout(id);

		sweeper.sweep();

		Post asked = postRepository.findById(id).orElseThrow();
		assertThat(asked.getModerationAttempts()).isEqualTo(1);
		assertThat(asked.getModerationRequestedAt()).isAfterOrEqualTo(before);
		assertThat(questionsAbout(id)).as("a fresh post-uploaded event, with every field, is queued").isEqualTo(questionsBefore + 1);
		sendVerdict(id);
		await().atMost(Duration.ofSeconds(15)).untilAsserted(
				() -> assertThat(postRepository.findById(id).orElseThrow().getStatus()).isEqualTo(PostStatus.PUBLISHED));
	}

	@Test
	void everyQuestionAboutAPostCarriesWhatTheAdminQueueShows() throws Exception {
		Long id = publishedPost("sw_display");
		leaveAs(id, PostStatus.PENDING, longAgo(), 0);
		sweeper.sweep();
		Post post = postRepository.findById(id).orElseThrow();

		var questions = outboxRepository.findAll().stream()
				.filter(e -> e.getTopic().equals(Topics.POST_UPLOADED) && e.getEventKey().equals(id.toString())).toList();

		assertThat(questions).as("the upload's own question and the sweeper's").hasSize(2).allSatisfy(question -> {
			var event = new com.fasterxml.jackson.databind.ObjectMapper().readValue(question.getPayload(),
					com.instaklon.events.post.PostUploadedEvent.class);
			assertThat(event.authorUsername()).isEqualTo("sw_display");
			assertThat(event.caption()).isEqualTo("sweeper test");
			assertThat(event.createdAtMillis()).isEqualTo(post.getCreatedAt().toEpochMilli());
			assertThat(event.mediaKey()).isEqualTo(post.getMediaKey());
			assertThat(event.thumbnailKey()).as("media-service records it (ADR-0014)").isNotNull().isEqualTo(post.getThumbnailKey());
		});
	}

	@Test
	void aPostThatHasOnlyJustBeenAskedAboutIsLeftAlone() throws IOException {
		Long id = publishedPost("sw_fresh");
		leaveAs(id, PostStatus.PENDING, Duration.ofSeconds(30), 0);

		sweeper.sweep();

		assertThat(postRepository.findById(id).orElseThrow().getModerationAttempts()).isZero();
	}

	@Test
	void aPostThatIsNotPendingIsLeftAlone() throws IOException {
		Long id = publishedPost("sw_done");
		leaveAs(id, PostStatus.PUBLISHED, longAgo(), 0);

		sweeper.sweep();

		assertThat(postRepository.findById(id).orElseThrow().getModerationAttempts()).isZero();
	}

	@Test
	void aPostWhoseEventIsStillWaitingInTheOutboxIsLeftAlone() throws IOException {
		Long id = publishedPost("sw_queued");
		outboxRelay.stop();
		OutboxEvent waiting = null;
		try {
			waiting = outboxRepository.save(OutboxEvent.builder().topic(Topics.POST_UPLOADED)
					.eventKey(id.toString()).payloadType("post-uploaded")
					.payload("{\"postId\":" + id + "}").build());
			leaveAs(id, PostStatus.PENDING, longAgo(), 0);

			sweeper.sweep();

			assertThat(postRepository.findById(id).orElseThrow().getModerationAttempts())
					.as("Kafka being down is not the model's fault, and the event is already queued").isZero();
		}
		finally {
			if (waiting != null) {
				outboxRepository.delete(waiting);
			}
			outboxRelay.start();
		}
	}

	@Test
	void aPostIsNotAskedAboutForeverBecauseItKeepsFailing() throws IOException {
		Long id = publishedPost("sw_limit");

		leaveAs(id, PostStatus.PENDING, longAgo(), maxAttempts);
		sweeper.sweep();
		assertThat(postRepository.findById(id).orElseThrow().getModerationAttempts()).as("limit reached").isEqualTo(maxAttempts);

		leaveAs(id, PostStatus.PENDING, longAgo(), maxAttempts - 1);
		sweeper.sweep();
		assertThat(postRepository.findById(id).orElseThrow().getModerationAttempts()).as("one left, used").isEqualTo(maxAttempts);
	}

}
