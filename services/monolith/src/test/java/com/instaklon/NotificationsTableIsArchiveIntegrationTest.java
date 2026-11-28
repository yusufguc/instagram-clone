package com.instaklon;

import com.instaklon.engagement.dto.CommentRequest;
import com.instaklon.events.Topics;
import com.instaklon.events.moderation.ModerationVerdict;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import jakarta.persistence.EntityManager;
import jakarta.persistence.metamodel.EntityType;
import jakarta.persistence.Table;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;

import java.time.Duration;
import java.util.Arrays;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The monolith's notifications table is an archive (ADR-0013, step 4): what was written before notification-service took
 * over stays, and nothing writes to it any more. The behavioural check runs every producer of a notification (like,
 * comment, follow, a rejected post) through the real endpoints and consumers, lets the events leave through Kafka, and
 * then compares the table with how it was. Two structural checks back it up: no entity maps the table and no listener
 * reads the notifications topic.
 */
class NotificationsTableIsArchiveIntegrationTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	PostRepository posts;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	EntityManager entityManager;

	@Autowired
	KafkaListenerEndpointRegistry listeners;

	private AuthResponse register(String name) {
		return restTemplate.postForEntity("/api/auth/register", new RegisterRequest(name, name + "@example.com", "password123"),
				AuthResponse.class).getBody();
	}

	private HttpEntity<Object> as(AuthResponse who, Object body) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(who.accessToken());
		return new HttpEntity<>(body, headers);
	}

	private Map<String, Object> archive() {
		return jdbc.queryForMap("SELECT count(*) AS n, coalesce(max(id), 0) AS max_id FROM notifications");
	}

	private long queued() {
		return jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE topic = ?", Long.class, Topics.NOTIFICATIONS);
	}

	@Test
	void likeCommentFollowAndRejectionQueueEventsAndLeaveTheTableAlone() throws Exception {
		AuthResponse author = register("arch_author");
		AuthResponse fan = register("arch_fan");
		Post post = posts.save(Post.builder().userId(author.userId()).caption("arch").status(PostStatus.PUBLISHED)
				.mediaKey("m/arch-" + java.util.UUID.randomUUID()).thumbnailKey("t/arch").build());
		Post pending = posts.save(Post.builder().userId(author.userId()).caption("arch pending").status(PostStatus.PENDING)
				.mediaKey("m/arch2-" + java.util.UUID.randomUUID()).thumbnailKey("t/arch2").build());
		Map<String, Object> before = archive();
		long queuedBefore = queued();

		restTemplate.exchange("/api/posts/" + post.getId() + "/like", HttpMethod.POST, as(fan, null), String.class);
		restTemplate.exchange("/api/posts/" + post.getId() + "/comments", HttpMethod.POST, as(fan, new CommentRequest("hi")), String.class);
		restTemplate.exchange("/api/users/" + author.userId() + "/follow", HttpMethod.POST, as(fan, null), String.class);
		deliverVerdict(pending.getId(), ModerationVerdict.REJECTED);

		await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(queued() - queuedBefore).isEqualTo(4));
		// Let the relay send them all, then give a consumer that should not exist time to show itself.
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(jdbc.queryForObject(
				"SELECT count(*) FROM outbox_events WHERE topic = ? AND sent_at IS NULL", Long.class, Topics.NOTIFICATIONS)).isZero());
		await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(6)).untilAsserted(() -> assertThat(archive()).isEqualTo(before));
	}

	@Test
	void noEntityMapsTheNotificationsTable() {
		assertThat(entityManager.getMetamodel().getEntities()).extracting(EntityType::getJavaType)
				.noneMatch(type -> type.isAnnotationPresent(Table.class) && type.getAnnotation(Table.class).name().equals("notifications"));
	}

	@Test
	void nothingInTheMonolithReadsTheNotificationsTopic() {
		assertThat(listeners.getListenerContainers()).extracting(MessageListenerContainer::getListenerId).isNotEmpty();
		assertThat(listeners.getListenerContainers()).noneMatch(container -> container.getContainerProperties().getTopics() != null
				&& Arrays.asList(container.getContainerProperties().getTopics()).contains(Topics.NOTIFICATIONS));
	}

}
