package com.instaklon;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.instaklon.engagement.dto.CommentRequest;
import com.instaklon.events.Topics;
import com.instaklon.events.notification.NotificationEvent;
import com.instaklon.events.notification.NotificationType;
import com.instaklon.follow.dto.FollowResponse;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import com.instaklon.user.dto.UpdatePrivacyRequest;
import com.instaklon.user.dto.UserResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The producer side of notifications: who is told about what. The monolith only writes a NotificationEvent to its
 * outbox (the row is written in the caller's transaction, so it is there when the request returns); storing and
 * serving notifications is notification-service's job (ADR-0013), tested there.
 */
class NotificationEventsIntegrationTest extends IntegrationTestBase {

	private static final ObjectMapper JSON = new ObjectMapper();

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	PostRepository posts;

	@Autowired
	JdbcTemplate jdbc;

	private AuthResponse register(String username) {
		return restTemplate.postForEntity("/api/auth/register", new RegisterRequest(username, username + "@example.com", "password123"),
				AuthResponse.class).getBody();
	}

	private HttpEntity<Void> as(AuthResponse who) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(who.accessToken());
		return new HttpEntity<>(headers);
	}

	private <T> HttpEntity<T> as(AuthResponse who, T body) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(who.accessToken());
		return new HttpEntity<>(body, headers);
	}

	/** Every notification event queued for this recipient, oldest first (the outbox key is the recipient). */
	private List<NotificationEvent> queuedFor(AuthResponse recipient) {
		return jdbc.queryForList("SELECT payload FROM outbox_events WHERE topic = ? AND event_key = ? ORDER BY id", String.class,
				Topics.NOTIFICATIONS, recipient.userId().toString()).stream().map(payload -> {
					try {
						return JSON.readValue(payload, NotificationEvent.class);
					}
					catch (Exception e) {
						throw new IllegalStateException(e);
					}
				}).toList();
	}

	private long count(AuthResponse recipient, NotificationType type) {
		return queuedFor(recipient).stream().filter(e -> e.type() == type).count();
	}

	private void follow(AuthResponse follower, AuthResponse target) {
		restTemplate.exchange("/api/users/" + target.userId() + "/follow", HttpMethod.POST, as(follower), String.class);
	}

	private FollowResponse requestToFollowPrivate(AuthResponse requester, AuthResponse owner) {
		restTemplate.exchange("/api/users/me/privacy", HttpMethod.PATCH, as(owner, new UpdatePrivacyRequest(true)), UserResponse.class);
		return restTemplate.exchange("/api/users/" + owner.userId() + "/follow", HttpMethod.POST, as(requester), FollowResponse.class).getBody();
	}

	private HttpStatus answer(AuthResponse owner, FollowResponse request, String action) {
		return (HttpStatus) restTemplate.exchange("/api/follow-requests/" + request.id() + "/" + action, HttpMethod.POST, as(owner),
				String.class).getStatusCode();
	}

	private Post publishedPost(AuthResponse author, String caption) {
		return posts.save(Post.builder().userId(author.userId()).caption(caption).status(PostStatus.PUBLISHED)
				.mediaKey("m/" + java.util.UUID.randomUUID() + "/" + caption).thumbnailKey("t/" + caption).build());
	}

	@Test
	void followingAPublicAccountQueuesAFollowEventForTheFollowee() {
		AuthResponse follower = register("ne_follower");
		AuthResponse followee = register("ne_followee");

		follow(follower, followee);

		assertThat(queuedFor(followee)).singleElement().satisfies(e -> {
			assertThat(e.type()).isEqualTo(NotificationType.FOLLOW);
			assertThat(e.actorUserId()).isEqualTo(follower.userId());
			assertThat(e.postId()).isNull();
			assertThat(e.eventId()).isNotNull();
		});
		assertThat(queuedFor(follower)).as("an instant follow sends no accepted notice").isEmpty();
	}

	@Test
	void followingAPrivateAccountQueuesNothingUntilApproval() {
		AuthResponse follower = register("ne_priv_follower");
		AuthResponse followee = register("ne_priv_followee");

		FollowResponse request = requestToFollowPrivate(follower, followee);
		assertThat(queuedFor(followee)).isEmpty();

		assertThat(answer(followee, request, "approve")).isEqualTo(HttpStatus.OK);

		assertThat(queuedFor(followee)).extracting(NotificationEvent::type).containsExactly(NotificationType.FOLLOW);
	}

	@Test
	void likingAndCommentingNotifyTheAuthorButNotYourself() {
		AuthResponse author = register("ne_author");
		AuthResponse fan = register("ne_fan");
		Post post = publishedPost(author, "notify me");

		restTemplate.exchange("/api/posts/" + post.getId() + "/like", HttpMethod.POST, as(author), String.class);
		restTemplate.exchange("/api/posts/" + post.getId() + "/comments", HttpMethod.POST, as(author, new CommentRequest("mine")), String.class);
		assertThat(queuedFor(author)).as("nothing for your own post").isEmpty();

		restTemplate.exchange("/api/posts/" + post.getId() + "/like", HttpMethod.POST, as(fan), String.class);
		restTemplate.exchange("/api/posts/" + post.getId() + "/comments", HttpMethod.POST, as(fan, new CommentRequest("nice!")), String.class);

		assertThat(queuedFor(author)).extracting(NotificationEvent::type).containsExactly(NotificationType.LIKE, NotificationType.COMMENT);
		assertThat(queuedFor(author)).allSatisfy(e -> {
			assertThat(e.actorUserId()).isEqualTo(fan.userId());
			assertThat(e.postId()).isEqualTo(post.getId());
		});
	}

	@Test
	void approvingARequestTellsTheRequesterAndRejectingTellsNoOne() {
		AuthResponse owner = register("ne_acc_owner");
		AuthResponse accepted = register("ne_acc_yes");
		AuthResponse rejected = register("ne_acc_no");
		FollowResponse yes = requestToFollowPrivate(accepted, owner);
		FollowResponse no = restTemplate.exchange("/api/users/" + owner.userId() + "/follow", HttpMethod.POST, as(rejected),
				FollowResponse.class).getBody();

		assertThat(answer(owner, yes, "approve")).isEqualTo(HttpStatus.OK);
		assertThat(answer(owner, no, "reject")).isEqualTo(HttpStatus.NO_CONTENT);

		assertThat(queuedFor(accepted)).singleElement().satisfies(e -> {
			assertThat(e.type()).isEqualTo(NotificationType.FOLLOW_ACCEPTED);
			assertThat(e.actorUserId()).isEqualTo(owner.userId());
		});
		assertThat(queuedFor(rejected)).isEmpty();
		assertThat(count(owner, NotificationType.FOLLOW)).as("only the approved request notifies the owner").isEqualTo(1);
	}

	@Test
	void aRequestCanBeAnsweredOnlyWhileItIsPendingSoItNotifiesOnce() {
		AuthResponse owner = register("ne_once_owner");
		AuthResponse requester = register("ne_once_req");
		FollowResponse request = requestToFollowPrivate(requester, owner);

		assertThat(answer(owner, request, "approve")).isEqualTo(HttpStatus.OK);
		assertThat(answer(owner, request, "approve")).isEqualTo(HttpStatus.NOT_FOUND);
		assertThat(answer(owner, request, "reject")).isEqualTo(HttpStatus.NOT_FOUND);

		assertThat(count(requester, NotificationType.FOLLOW_ACCEPTED)).isEqualTo(1);
		assertThat(count(owner, NotificationType.FOLLOW)).isEqualTo(1);
		assertThat(restTemplate.exchange("/api/users/" + owner.userId() + "/followers", HttpMethod.GET, as(owner), String.class).getBody())
				.contains("ne_once_req");
	}

}
