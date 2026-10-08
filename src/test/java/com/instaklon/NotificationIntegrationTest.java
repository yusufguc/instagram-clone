package com.instaklon;

import com.instaklon.engagement.dto.CommentRequest;
import com.instaklon.notification.NotificationType;
import com.instaklon.notification.dto.NotificationResponse;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import com.instaklon.user.dto.UpdatePrivacyRequest;
import com.instaklon.user.dto.UserResponse;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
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
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Covers user story 13 (notified on follow/like/comment) end to end
 * through real Kafka: NotificationPublisher sends an event,
 * NotificationConsumer stores it, GET /api/notifications reads it back.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@ActiveProfiles("test")
class NotificationIntegrationTest {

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

	private AuthResponse register(String username, String email) {
		return restTemplate.postForEntity(
				"/api/auth/register", new RegisterRequest(username, email, "password123"), AuthResponse.class)
				.getBody();
	}

	private HttpHeaders authHeaders(String accessToken) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(accessToken);
		return headers;
	}

	private byte[] tinyPngBytes() throws IOException {
		BufferedImage image = new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(image, "png", out);
		return out.toByteArray();
	}

	private PostResponse createPublishedPost(String accessToken, String caption) throws IOException {
		HttpHeaders headers = authHeaders(accessToken);
		headers.setContentType(MediaType.MULTIPART_FORM_DATA);

		MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
		body.add("caption", caption);
		body.add("image", new ByteArrayResource(tinyPngBytes()) {
			@Override
			public String getFilename() {
				return "test.png";
			}
		});

		PostResponse created = restTemplate.exchange(
				"/api/posts", HttpMethod.POST, new HttpEntity<>(body, headers), PostResponse.class).getBody();

		HttpHeaders getHeaders = authHeaders(accessToken);
		Awaitility.await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
			PostResponse current = restTemplate.exchange(
					"/api/posts/" + created.id(), HttpMethod.GET, new HttpEntity<>(getHeaders), PostResponse.class)
					.getBody();
			assertThat(current.status()).isEqualTo(com.instaklon.post.PostStatus.PUBLISHED);
		});

		return created;
	}

	private NotificationResponse[] getNotifications(String accessToken) {
		return restTemplate.exchange("/api/notifications", HttpMethod.GET,
				new HttpEntity<>(authHeaders(accessToken)), NotificationResponse[].class).getBody();
	}

	@Test
	void followingAPublicAccountNotifiesImmediately() {
		AuthResponse follower = register("notif_follower", "notif_follower@example.com");
		AuthResponse followee = register("notif_followee", "notif_followee@example.com");

		restTemplate.exchange("/api/users/" + followee.userId() + "/follow", HttpMethod.POST,
				new HttpEntity<>(authHeaders(follower.accessToken())), String.class);

		Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
				assertThat(getNotifications(followee.accessToken()))
						.anyMatch(n -> n.type() == NotificationType.FOLLOW
								&& n.actorUserId().equals(follower.userId())));
	}

	@Test
	void followingAPrivateAccountOnlyNotifiesOnApproval() {
		AuthResponse follower = register("notif_priv_follower", "notif_priv_follower@example.com");
		AuthResponse followee = register("notif_priv_followee", "notif_priv_followee@example.com");

		restTemplate.exchange("/api/users/me/privacy", HttpMethod.PATCH,
				new HttpEntity<>(new UpdatePrivacyRequest(true), authHeaders(followee.accessToken())),
				UserResponse.class);

		ResponseEntity<com.instaklon.follow.dto.FollowResponse> followResponse = restTemplate.exchange(
				"/api/users/" + followee.userId() + "/follow", HttpMethod.POST,
				new HttpEntity<>(authHeaders(follower.accessToken())), com.instaklon.follow.dto.FollowResponse.class);
		Long requestId = followResponse.getBody().id();

		// not notified yet — still pending
		assertThat(getNotifications(followee.accessToken())).isEmpty();

		restTemplate.exchange("/api/follow-requests/" + requestId + "/approve", HttpMethod.POST,
				new HttpEntity<>(authHeaders(followee.accessToken())), String.class);

		Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
				assertThat(getNotifications(followee.accessToken()))
						.anyMatch(n -> n.type() == NotificationType.FOLLOW));
	}

	@Test
	void likingAndCommentingNotifyTheAuthorButNotYourself() throws IOException {
		AuthResponse author = register("notif_author", "notif_author@example.com");
		AuthResponse fan = register("notif_fan", "notif_fan@example.com");
		PostResponse post = createPublishedPost(author.accessToken(), "notify me");

		// author liking their own post must not self-notify
		restTemplate.exchange("/api/posts/" + post.id() + "/like", HttpMethod.POST,
				new HttpEntity<>(authHeaders(author.accessToken())), String.class);

		restTemplate.exchange("/api/posts/" + post.id() + "/comments", HttpMethod.POST,
				new HttpEntity<>(new CommentRequest("nice!"), authHeaders(fan.accessToken())), String.class);

		Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
			NotificationResponse[] notifications = getNotifications(author.accessToken());
			assertThat(Arrays.stream(notifications).noneMatch(n -> n.type() == NotificationType.LIKE)).isTrue();
			assertThat(notifications).anyMatch(n -> n.type() == NotificationType.COMMENT
					&& n.actorUserId().equals(fan.userId()) && n.actorUsername().equals("notif_fan"));
		});
	}

	@Test
	void markingANotificationAsReadIsReflectedOnTheNextRead() {
		AuthResponse follower = register("notif_mark_follower", "notif_mark_follower@example.com");
		AuthResponse followee = register("notif_mark_followee", "notif_mark_followee@example.com");

		restTemplate.exchange("/api/users/" + followee.userId() + "/follow", HttpMethod.POST,
				new HttpEntity<>(authHeaders(follower.accessToken())), String.class);

		Awaitility.await().atMost(Duration.ofSeconds(10))
				.untilAsserted(() -> assertThat(getNotifications(followee.accessToken())).isNotEmpty());

		Long notificationId = getNotifications(followee.accessToken())[0].id();
		assertThat(getNotifications(followee.accessToken())[0].read()).isFalse();

		ResponseEntity<Void> response = restTemplate.exchange(
				"/api/notifications/" + notificationId + "/read", HttpMethod.POST,
				new HttpEntity<>(authHeaders(followee.accessToken())), Void.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

		assertThat(getNotifications(followee.accessToken())[0].read()).isTrue();
	}

}
