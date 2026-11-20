package com.instaklon;

import com.instaklon.events.notification.NotificationType;
import com.instaklon.notification.Notification;
import com.instaklon.notification.NotificationRepository;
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

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The JSON of the notification API, byte for byte. notification-service answers the same URLs (ADR-0013) and its
 * NotificationJsonContractTest asserts the same shape; the frontend's generated types depend on both.
 */
class NotificationJsonShapeTest extends IntegrationTestBase {

	private static final Instant CREATED = Instant.parse("2026-03-04T05:06:07.891Z");

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	NotificationRepository notifications;

	@Autowired
	PostRepository posts;

	private AuthResponse user(String name) {
		return restTemplate.postForEntity("/api/auth/register", new RegisterRequest(name, name + "@example.com", "password123"),
				AuthResponse.class).getBody();
	}

	private Long save(long recipient, NotificationType type, Long actor, Long post, boolean read) {
		return notifications.save(Notification.builder().recipientUserId(recipient).type(type).actorUserId(actor).postId(post)
				.read(read).createdAt(CREATED).build()).getId();
	}

	private String get(AuthResponse who, String path) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(who.accessToken());
		return restTemplate.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class).getBody();
	}

	@Test
	void aNotificationIsWrittenWithTheFieldsTheServiceWritesToo() {
		AuthResponse me = user("shape_me");
		AuthResponse actor = user("shape_actor");
		Long post = posts.save(Post.builder().userId(actor.userId()).caption("shape").status(PostStatus.PUBLISHED)
				.mediaKey("m/shape").thumbnailKey("t/shape").build()).getId();
		long rejected = save(me.userId(), NotificationType.POST_REJECTED, null, post, true);
		long follow = save(me.userId(), NotificationType.FOLLOW, actor.userId(), null, true);
		long like = save(me.userId(), NotificationType.LIKE, actor.userId(), post, false);

		assertThat(get(me, "/api/notifications")).isEqualTo("["
				+ "{\"id\":" + like + ",\"type\":\"LIKE\",\"actorUserId\":" + actor.userId() + ",\"actorUsername\":\"shape_actor\",\"postId\":" + post + ",\"read\":false,\"createdAt\":\"2026-03-04T05:06:07.891Z\"},"
				+ "{\"id\":" + follow + ",\"type\":\"FOLLOW\",\"actorUserId\":" + actor.userId() + ",\"actorUsername\":\"shape_actor\",\"read\":true,\"createdAt\":\"2026-03-04T05:06:07.891Z\"},"
				+ "{\"id\":" + rejected + ",\"type\":\"POST_REJECTED\",\"postId\":" + post + ",\"read\":true,\"createdAt\":\"2026-03-04T05:06:07.891Z\"}]");
		assertThat(get(me, "/api/notifications/unread-count")).isEqualTo("{\"count\":1}");
	}

}
