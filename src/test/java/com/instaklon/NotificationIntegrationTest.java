package com.instaklon;

import com.instaklon.engagement.dto.CommentRequest;
import com.instaklon.notification.NotificationType;
import com.instaklon.notification.dto.NotificationResponse;
import com.instaklon.notification.dto.UnreadCountResponse;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import com.instaklon.follow.dto.FollowResponse;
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

	@Autowired
	com.instaklon.notification.NotificationConsumer consumer;

	@Autowired
	com.instaklon.notification.NotificationRepository notifications;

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

	private long unreadCount(AuthResponse who) {
		return restTemplate.exchange("/api/notifications/unread-count", HttpMethod.GET,
				new HttpEntity<>(authHeaders(who.accessToken())), UnreadCountResponse.class).getBody().count();
	}

	private void follow(AuthResponse follower, AuthResponse target) {
		restTemplate.exchange("/api/users/" + target.userId() + "/follow", HttpMethod.POST,
				new HttpEntity<>(authHeaders(follower.accessToken())), String.class);
	}

	@Test
	void theUnreadCountFollowsReadingOneAndReadingAll() {
		AuthResponse owner = register("notif_cnt_owner", "notif_cnt_owner@example.com");
		AuthResponse a = register("notif_cnt_a", "notif_cnt_a@example.com");
		AuthResponse b = register("notif_cnt_b", "notif_cnt_b@example.com");
		AuthResponse c = register("notif_cnt_c", "notif_cnt_c@example.com");
		assertThat(unreadCount(owner)).isZero();

		follow(a, owner);
		follow(b, owner);
		follow(c, owner);
		Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(unreadCount(owner)).isEqualTo(3));

		Long first = getNotifications(owner.accessToken())[0].id();
		restTemplate.exchange("/api/notifications/" + first + "/read", HttpMethod.POST,
				new HttpEntity<>(authHeaders(owner.accessToken())), Void.class);
		assertThat(unreadCount(owner)).isEqualTo(2);

		ResponseEntity<Void> all = restTemplate.exchange("/api/notifications/read-all", HttpMethod.POST,
				new HttpEntity<>(authHeaders(owner.accessToken())), Void.class);
		assertThat(all.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
		assertThat(unreadCount(owner)).isZero();
		assertThat(getNotifications(owner.accessToken())).hasSize(3).allMatch(NotificationResponse::read);
	}

	@Test
	void readingAllLeavesOtherPeoplesNotificationsUntouched() {
		AuthResponse one = register("notif_iso_one", "notif_iso_one@example.com");
		AuthResponse two = register("notif_iso_two", "notif_iso_two@example.com");
		AuthResponse fan = register("notif_iso_fan", "notif_iso_fan@example.com");
		follow(fan, one);
		follow(fan, two);
		Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
			assertThat(unreadCount(one)).isEqualTo(1);
			assertThat(unreadCount(two)).isEqualTo(1);
		});

		restTemplate.exchange("/api/notifications/read-all", HttpMethod.POST,
				new HttpEntity<>(authHeaders(one.accessToken())), Void.class);

		assertThat(unreadCount(one)).isZero();
		assertThat(unreadCount(two)).isEqualTo(1);
	}

	@Test
	void theListIsNewestFirstAndCappedByTheLimit() {
		AuthResponse owner = register("notif_lim_owner", "notif_lim_owner@example.com");
		AuthResponse[] fans = new AuthResponse[3];
		for (int i = 0; i < 3; i++) {
			fans[i] = register("notif_lim_fan" + i, "notif_lim_fan" + i + "@example.com");
			follow(fans[i], owner);
			int expected = i + 1;
			Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(unreadCount(owner)).isEqualTo(expected));
		}

		NotificationResponse[] two = notifications(owner, "?limit=2");
		assertThat(two).extracting(NotificationResponse::actorUserId).containsExactly(fans[2].userId(), fans[1].userId());
		assertThat(notifications(owner, "?limit=0")).hasSize(1);
		assertThat(notifications(owner, "?limit=-3")).hasSize(1);
		assertThat(notifications(owner, "?limit=100000")).hasSize(3);
	}

	private NotificationResponse[] notifications(AuthResponse who, String query) {
		return restTemplate.exchange("/api/notifications" + query, HttpMethod.GET,
				new HttpEntity<>(authHeaders(who.accessToken())), NotificationResponse[].class).getBody();
	}

	private FollowResponse requestToFollowPrivate(AuthResponse requester, AuthResponse owner) {
		restTemplate.exchange("/api/users/me/privacy", HttpMethod.PATCH,
				new HttpEntity<>(new UpdatePrivacyRequest(true), authHeaders(owner.accessToken())), UserResponse.class);
		return restTemplate.exchange("/api/users/" + owner.userId() + "/follow", HttpMethod.POST,
				new HttpEntity<>(authHeaders(requester.accessToken())), FollowResponse.class).getBody();
	}

	private HttpStatus answer(AuthResponse owner, FollowResponse request, String action) {
		return (HttpStatus) restTemplate.exchange("/api/follow-requests/" + request.id() + "/" + action, HttpMethod.POST,
				new HttpEntity<>(authHeaders(owner.accessToken())), String.class).getStatusCode();
	}

	private long countOfType(AuthResponse who, NotificationType type) {
		return Arrays.stream(getNotifications(who.accessToken())).filter(n -> n.type() == type).count();
	}

	@Test
	void approvingARequestTellsTheRequesterAndRejectingTellsNoOne() {
		AuthResponse owner = register("notif_acc_owner", "notif_acc_owner@example.com");
		AuthResponse accepted = register("notif_acc_yes", "notif_acc_yes@example.com");
		AuthResponse rejected = register("notif_acc_no", "notif_acc_no@example.com");
		FollowResponse yes = requestToFollowPrivate(accepted, owner);
		FollowResponse no = restTemplate.exchange("/api/users/" + owner.userId() + "/follow", HttpMethod.POST,
				new HttpEntity<>(authHeaders(rejected.accessToken())), FollowResponse.class).getBody();

		assertThat(answer(owner, yes, "approve")).isEqualTo(HttpStatus.OK);
		assertThat(answer(owner, no, "reject")).isEqualTo(HttpStatus.NO_CONTENT);

		Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
				assertThat(getNotifications(accepted.accessToken())).anyMatch(n ->
						n.type() == NotificationType.FOLLOW_ACCEPTED && n.actorUserId().equals(owner.userId())
								&& n.actorUsername().equals("notif_acc_owner") && !n.read()));
		// give a wrongly sent notification time to arrive before saying there is none
		Awaitility.await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(6)).untilAsserted(() -> {
			assertThat(getNotifications(rejected.accessToken())).isEmpty();
			assertThat(countOfType(accepted, NotificationType.FOLLOW_ACCEPTED)).isEqualTo(1);
		});
	}

	@Test
	void aPublicAccountsInstantFollowDoesNotSendAnAcceptedNotice() {
		AuthResponse follower = register("notif_pub_follower", "notif_pub_follower@example.com");
		AuthResponse publicOne = register("notif_pub_target", "notif_pub_target@example.com");

		follow(follower, publicOne);

		Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
				assertThat(getNotifications(publicOne.accessToken())).isNotEmpty());
		Awaitility.await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() ->
				assertThat(getNotifications(follower.accessToken())).isEmpty());
	}

	@Test
	void aRequestCanBeAnsweredOnlyWhileItIsPending() {
		AuthResponse owner = register("notif_once_owner", "notif_once_owner@example.com");
		AuthResponse requester = register("notif_once_req", "notif_once_req@example.com");
		FollowResponse request = requestToFollowPrivate(requester, owner);

		assertThat(answer(owner, request, "approve")).isEqualTo(HttpStatus.OK);
		assertThat(answer(owner, request, "approve")).isEqualTo(HttpStatus.NOT_FOUND);
		assertThat(answer(owner, request, "reject")).isEqualTo(HttpStatus.NOT_FOUND); // must not undo the follow

		Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
				assertThat(countOfType(requester, NotificationType.FOLLOW_ACCEPTED)).isEqualTo(1));
		Awaitility.await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
			assertThat(countOfType(requester, NotificationType.FOLLOW_ACCEPTED)).isEqualTo(1);
			assertThat(countOfType(owner, NotificationType.FOLLOW)).isEqualTo(1);
		});
		ResponseEntity<String> followers = restTemplate.exchange("/api/users/" + owner.userId() + "/followers",
				HttpMethod.GET, new HttpEntity<>(authHeaders(owner.accessToken())), String.class);
		assertThat(followers.getBody()).contains("notif_once_req");
	}

	@Test
	void theSameEventDeliveredTwiceNotifiesOnce() {
		AuthResponse actor = register("notif_dup_actor", "notif_dup_actor@example.com");
		AuthResponse recipient = register("notif_dup_recipient", "notif_dup_recipient@example.com");
		var event = new com.instaklon.notification.event.NotificationEvent(NotificationType.COMMENT, recipient.userId(),
				actor.userId(), null);

		consumer.onNotificationEvent(event);
		consumer.onNotificationEvent(event);

		assertThat(getNotifications(recipient.accessToken())).hasSize(1);
	}

	@Test
	void twoDistinctCommentsStillNotifyTwice() {
		AuthResponse actor = register("notif_cmt_actor", "notif_cmt_actor@example.com");
		AuthResponse recipient = register("notif_cmt_recipient", "notif_cmt_recipient@example.com");

		consumer.onNotificationEvent(new com.instaklon.notification.event.NotificationEvent(NotificationType.COMMENT,
				recipient.userId(), actor.userId(), null));
		consumer.onNotificationEvent(new com.instaklon.notification.event.NotificationEvent(NotificationType.COMMENT,
				recipient.userId(), actor.userId(), null));

		assertThat(getNotifications(recipient.accessToken())).hasSize(2);
	}

	@Test
	void anEventFromBeforeEventIdsExistedIsStillStored() {
		AuthResponse actor = register("notif_old_actor", "notif_old_actor@example.com");
		AuthResponse recipient = register("notif_old_recipient", "notif_old_recipient@example.com");

		consumer.onNotificationEvent(new com.instaklon.notification.event.NotificationEvent(NotificationType.FOLLOW,
				recipient.userId(), actor.userId(), null, null));

		assertThat(getNotifications(recipient.accessToken())).hasSize(1);
	}

	@Test
	void likingUnlikingAndLikingAgainNotifiesOnce() throws Exception {
		AuthResponse author = register("notif_relike_author", "notif_relike_author@example.com");
		AuthResponse fan = register("notif_relike_fan", "notif_relike_fan@example.com");
		PostResponse post = createPublishedPost(author.accessToken(), "relike");
		HttpEntity<Void> fanRequest = new HttpEntity<>(authHeaders(fan.accessToken()));

		restTemplate.exchange("/api/posts/" + post.id() + "/like", HttpMethod.POST, fanRequest, String.class);
		restTemplate.exchange("/api/posts/" + post.id() + "/like", HttpMethod.DELETE, fanRequest, String.class);
		restTemplate.exchange("/api/posts/" + post.id() + "/like", HttpMethod.POST, fanRequest, String.class);
		// Same key (the author), so topic order is send order: once the comment has arrived the second like has been handled.
		restTemplate.exchange("/api/posts/" + post.id() + "/comments", HttpMethod.POST,
				new HttpEntity<>(java.util.Map.of("body", "marker"), authHeaders(fan.accessToken())), String.class);

		Awaitility.await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
				assertThat(getNotifications(author.accessToken())).anyMatch(n -> n.type() == NotificationType.COMMENT));
		assertThat(getNotifications(author.accessToken())).filteredOn(n -> n.type() == NotificationType.LIKE).hasSize(1);
	}

}
