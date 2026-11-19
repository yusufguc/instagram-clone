package com.instaklon;

import com.instaklon.events.Topics;
import com.instaklon.events.moderation.ModerationVerdict;
import com.instaklon.events.moderation.PostModeratedEvent;
import com.instaklon.events.moderation.PostReviewedEvent;
import com.instaklon.events.moderation.ReviewDecision;
import com.instaklon.events.notification.NotificationType;
import com.instaklon.notification.dto.NotificationResponse;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The monolith's half of the admin review (ADR-0012): moderation-service decides who may do what and announces the
 * decision as {@code post-reviewed}; the monolith alone writes {@code posts.status} and tells the author. This test
 * plays moderation-service by publishing those messages.
 */
class PostReviewedConsumerIntegrationTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	PostRepository postRepository;

	@Autowired
	KafkaTemplate<String, Object> kafkaTemplate;

	private AuthResponse register(String username) {
		return restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest(username, username + "@example.com", "password123"), AuthResponse.class).getBody();
	}

	private Post post(AuthResponse author, PostStatus status, String caption) {
		return postRepository.save(Post.builder().userId(author.userId()).caption(caption).status(status)
				.mediaKey("m/" + caption).thumbnailKey("t/" + caption).build());
	}

	private void decide(Long postId, ReviewDecision decision) throws Exception {
		kafkaTemplate.send(Topics.POST_REVIEWED, String.valueOf(postId),
				new PostReviewedEvent(postId, decision, 99L, System.currentTimeMillis())).get();
	}

	private PostStatus statusOf(Post post) {
		return postRepository.findById(post.getId()).orElseThrow().getStatus();
	}

	private List<NotificationResponse> notifications(AuthResponse who, Post post) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(who.accessToken());
		return Arrays.stream(restTemplate.exchange("/api/notifications", HttpMethod.GET, new HttpEntity<>(headers),
				NotificationResponse[].class).getBody()).filter(n -> post.getId().equals(n.postId())).toList();
	}

	/** Proof that everything sent before has been consumed: the topic is read in order, so a later message is applied after it. */
	private void waitUntilConsumed(AuthResponse author) throws Exception {
		Post marker = post(author, PostStatus.FLAGGED, "marker " + System.nanoTime());
		decide(marker.getId(), ReviewDecision.APPROVED);
		await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(statusOf(marker)).isEqualTo(PostStatus.PUBLISHED));
	}

	@Test
	void anApprovalPublishesAFlaggedPostAndTellsNobody() throws Exception {
		AuthResponse author = register("rev1_author");
		Post flagged = post(author, PostStatus.FLAGGED, "rev1 flagged");

		decide(flagged.getId(), ReviewDecision.APPROVED);

		await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(statusOf(flagged)).isEqualTo(PostStatus.PUBLISHED));
		waitUntilConsumed(author);
		await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(8))
				.untilAsserted(() -> assertThat(notifications(author, flagged)).isEmpty());
	}

	@Test
	void aRejectionTakesAFlaggedPostDownAndTellsTheAuthorOnce() throws Exception {
		AuthResponse author = register("rev2_author");
		Post flagged = post(author, PostStatus.FLAGGED, "rev2 flagged");

		decide(flagged.getId(), ReviewDecision.REJECTED);

		await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(statusOf(flagged)).isEqualTo(PostStatus.REJECTED));
		await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(notifications(author, flagged))
				.extracting(NotificationResponse::type).containsExactly(NotificationType.POST_REJECTED));
	}

	@Test
	void aRestorationPublishesARejectedPostAndTellsTheAuthor() throws Exception {
		AuthResponse author = register("rev3_author");
		Post rejected = post(author, PostStatus.REJECTED, "rev3 rejected");

		decide(rejected.getId(), ReviewDecision.RESTORED);

		await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(statusOf(rejected)).isEqualTo(PostStatus.PUBLISHED));
		await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(notifications(author, rejected))
				.extracting(NotificationResponse::type).containsExactly(NotificationType.POST_RESTORED));
	}

	@Test
	void aDecisionDeliveredTwiceChangesAndNotifiesOnce() throws Exception {
		AuthResponse author = register("rev4_author");
		Post flagged = post(author, PostStatus.FLAGGED, "rev4 flagged");

		decide(flagged.getId(), ReviewDecision.REJECTED);
		decide(flagged.getId(), ReviewDecision.REJECTED);
		decide(flagged.getId(), ReviewDecision.RESTORED);
		decide(flagged.getId(), ReviewDecision.RESTORED);
		await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(statusOf(flagged)).isEqualTo(PostStatus.PUBLISHED));
		waitUntilConsumed(author);

		// Notifications travel through the outbox and Kafka: wait for them, then see that no duplicate follows.
		await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(12)).untilAsserted(() ->
				assertThat(notifications(author, flagged)).extracting(NotificationResponse::type)
						.containsExactlyInAnyOrder(NotificationType.POST_REJECTED, NotificationType.POST_RESTORED));
	}

	@Test
	void aDecisionThatDoesNotStartFromThePostsStateIsIgnored() throws Exception {
		AuthResponse author = register("rev5_author");
		Post published = post(author, PostStatus.PUBLISHED, "rev5 published");
		Post rejected = post(author, PostStatus.REJECTED, "rev5 rejected");

		decide(published.getId(), ReviewDecision.REJECTED);
		decide(published.getId(), ReviewDecision.RESTORED);
		decide(rejected.getId(), ReviewDecision.APPROVED);
		waitUntilConsumed(author);

		assertThat(statusOf(published)).isEqualTo(PostStatus.PUBLISHED);
		assertThat(statusOf(rejected)).isEqualTo(PostStatus.REJECTED);
		await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(8)).untilAsserted(() -> {
			assertThat(notifications(author, published)).isEmpty();
			assertThat(notifications(author, rejected)).isEmpty();
		});
	}

	@Test
	void aDecisionForAPostThatIsGoneIsIgnoredAndTheNextOneStillWorks() throws Exception {
		AuthResponse author = register("rev6_author");

		decide(987_654_321L, ReviewDecision.APPROVED);

		waitUntilConsumed(author);
	}

	@Test
	void aDecisionOnAPendingPostAppliesAtOnceAndTheLateVerdictChangesNothingAndNotifiesNoOne() throws Exception {
		AuthResponse author = register("rev7_author");
		Post approved = post(author, PostStatus.PENDING, "rev7 approved");
		Post rejected = post(author, PostStatus.PENDING, "rev7 rejected");
		Post restored = post(author, PostStatus.PENDING, "rev7 restored");

		// The admin queue is fed by a verdict the monolith has not consumed yet: the decision is authoritative.
		decide(approved.getId(), ReviewDecision.APPROVED);
		decide(rejected.getId(), ReviewDecision.REJECTED);
		decide(restored.getId(), ReviewDecision.RESTORED);

		await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
			assertThat(statusOf(approved)).isEqualTo(PostStatus.PUBLISHED);
			assertThat(statusOf(rejected)).isEqualTo(PostStatus.REJECTED);
			assertThat(statusOf(restored)).isEqualTo(PostStatus.PUBLISHED);
		});

		// The verdict that was still on its way, in the worst case for each post.
		for (Post late : List.of(approved, rejected, restored)) {
			kafkaTemplate.send(Topics.POST_MODERATED, String.valueOf(late.getId()),
					new PostModeratedEvent(late.getId(), ModerationVerdict.REJECTED, 0.9)).get();
		}
		waitUntilConsumed(author);

		assertThat(statusOf(approved)).isEqualTo(PostStatus.PUBLISHED);
		assertThat(statusOf(rejected)).isEqualTo(PostStatus.REJECTED);
		assertThat(statusOf(restored)).isEqualTo(PostStatus.PUBLISHED);
		await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(12)).untilAsserted(() -> {
			assertThat(notifications(author, approved)).isEmpty();
			assertThat(notifications(author, rejected)).extracting(NotificationResponse::type)
					.containsExactly(NotificationType.POST_REJECTED);
			assertThat(notifications(author, restored)).extracting(NotificationResponse::type)
					.containsExactly(NotificationType.POST_RESTORED);
		});
	}

}
