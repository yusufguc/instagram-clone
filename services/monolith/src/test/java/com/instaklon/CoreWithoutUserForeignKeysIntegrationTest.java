package com.instaklon;

import com.instaklon.common.security.JwtService;
import com.instaklon.common.security.UserPrincipal;
import com.instaklon.engagement.dto.CommentRequest;
import com.instaklon.engagement.dto.LikeResponse;
import com.instaklon.events.moderation.ModerationVerdict;
import com.instaklon.follow.FollowStatus;
import com.instaklon.follow.dto.FollowResponse;
import com.instaklon.post.PostStatus;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.user.Role;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import com.instaklon.user.dto.UserResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * ADR-0017 step 3, V25: core's tables no longer reference users(id), so a user whose event has not arrived yet (the token
 * proves the account exists) can follow, post, like and comment, and the checks the foreign keys used to make for ids that
 * come from the request are made in code (404).
 */
class CoreWithoutUserForeignKeysIntegrationTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	JwtService jwtService;

	private AuthResponse register(String name) {
		return restTemplate.postForEntity("/api/auth/register", new RegisterRequest(name, name + "@example.com", "password123"),
				AuthResponse.class).getBody();
	}

	private static HttpEntity<Object> as(String token, Object body) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(token);
		return new HttpEntity<>(body, headers);
	}

	/** A token for an account that exists in identity but that core has no row for yet. */
	private record Newcomer(long id, String token) {
	}

	private Newcomer newcomer() {
		long id = 6_000_000_000L + ThreadLocalRandom.current().nextLong(1_000_000_000L);
		return new Newcomer(id, jwtService.generateToken(new UserPrincipal(id, "newcomer" + id + "@example.com", Role.USER)));
	}

	private long countRows(String table, String column, long id) {
		return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE " + column + " = ?", Long.class, id);
	}

	@Test
	void theMigrationDroppedExactlyTheForeignKeysToUsersThatItShould() {
		List<String> remaining = jdbc.queryForList("""
				SELECT conrelid::regclass::text || '.' || conname FROM pg_constraint
				WHERE contype = 'f' AND confrelid = 'users'::regclass ORDER BY 1""", String.class);

		// refresh_tokens goes away with step 5 and notifications is an archive: both keep theirs.
		assertThat(remaining).containsExactlyInAnyOrder("refresh_tokens.refresh_tokens_user_id_fkey",
				"notifications.notifications_recipient_user_id_fkey", "notifications.notifications_actor_user_id_fkey");
	}

	@Test
	void emailAndPasswordHashAcceptNull() {
		long id = 7_000_000_000L + ThreadLocalRandom.current().nextLong(1_000_000_000L);

		jdbc.update("INSERT INTO users (id, username, email, password_hash, role, is_private, created_at) VALUES (?, ?, NULL, NULL, 'USER', false, now())",
				id, "nocreds_" + id);

		assertThat(countRows("users", "id", id)).isEqualTo(1);
	}

	@Test
	void socialRowsOfAUserWithoutARowAreStored() {
		long ghost = 8_000_000_000L + ThreadLocalRandom.current().nextLong(1_000_000_000L);
		long other = ghost + 1;

		Long postId = jdbc.queryForObject("""
				INSERT INTO posts (user_id, caption, status, media_key, created_at) VALUES (?, 'c', 'PUBLISHED', ?, now()) RETURNING id""",
				Long.class, ghost, "posts/" + java.util.UUID.randomUUID() + ".png");
		jdbc.update("INSERT INTO follows (follower_id, followee_id, status, created_at) VALUES (?, ?, 'ACCEPTED', now())", ghost, other);
		jdbc.update("INSERT INTO likes (post_id, user_id, created_at) VALUES (?, ?, now())", postId, ghost);
		jdbc.update("INSERT INTO comments (post_id, user_id, body, created_at) VALUES (?, ?, 'hi', now())", postId, ghost);
		jdbc.update("INSERT INTO moderation_decisions (post_id, admin_user_id, decision, created_at) VALUES (?, ?, 'APPROVED', now())", postId, ghost);

		assertThat(countRows("posts", "user_id", ghost)).isEqualTo(1);
		assertThat(countRows("follows", "follower_id", ghost)).isEqualTo(1);
		assertThat(countRows("follows", "followee_id", other)).isEqualTo(1);
		assertThat(countRows("likes", "user_id", ghost)).isEqualTo(1);
		assertThat(countRows("comments", "user_id", ghost)).isEqualTo(1);
		assertThat(countRows("moderation_decisions", "admin_user_id", ghost)).isEqualTo(1);
	}

	@Test
	void aUserCoreHasNotHeardOfYetCanFollowPostLikeAndComment() throws Exception {
		AuthResponse known = register("nofk_known");
		Newcomer ghost = newcomer();

		ResponseEntity<FollowResponse> follow = restTemplate.exchange("/api/users/" + known.userId() + "/follow", HttpMethod.POST,
				as(ghost.token(), null), FollowResponse.class);
		assertThat(follow.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		assertThat(follow.getBody().status()).isEqualTo(FollowStatus.ACCEPTED);

		ResponseEntity<PostResponse> post = restTemplate.exchange("/api/posts", HttpMethod.POST, as(ghost.token(), newPost("from a newcomer")),
				PostResponse.class);
		assertThat(post.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		assertThat(countRows("posts", "user_id", ghost.id())).isEqualTo(1);

		PostResponse knownPost = restTemplate.exchange("/api/posts", HttpMethod.POST, as(known.accessToken(), newPost("known's")),
				PostResponse.class).getBody();
		deliverVerdict(knownPost.id(), ModerationVerdict.SAFE);
		await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(restTemplate.exchange("/api/posts/" + knownPost.id(),
				HttpMethod.GET, as(known.accessToken(), null), PostResponse.class).getBody().status()).isEqualTo(PostStatus.PUBLISHED));

		ResponseEntity<LikeResponse> like = restTemplate.exchange("/api/posts/" + knownPost.id() + "/like", HttpMethod.POST,
				as(ghost.token(), null), LikeResponse.class);
		assertThat(like.getStatusCode().is2xxSuccessful()).isTrue();
		ResponseEntity<String> comment = restTemplate.exchange("/api/posts/" + knownPost.id() + "/comments", HttpMethod.POST,
				as(ghost.token(), new CommentRequest("welcome")), String.class);
		assertThat(comment.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		assertThat(countRows("likes", "user_id", ghost.id())).isEqualTo(1);
		assertThat(countRows("comments", "user_id", ghost.id())).isEqualTo(1);

		// Lists that name the newcomer show nobody they do not know a name for, instead of failing.
		ResponseEntity<String> followers = restTemplate.exchange("/api/users/" + known.userId() + "/followers", HttpMethod.GET,
				as(known.accessToken(), null), String.class);
		assertThat(followers.getStatusCode()).isEqualTo(HttpStatus.OK);
	}

	@Test
	void aPrivateAccountsPendingRequestFromAnUnknownFollowerIsListedOnceTheNameIsKnown() {
		AuthResponse owner = register("nofk_private");
		restTemplate.exchange("/api/users/me/privacy", HttpMethod.PATCH, as(owner.accessToken(), new com.instaklon.user.dto.UpdatePrivacyRequest(true)),
				UserResponse.class);
		Newcomer ghost = newcomer();

		ResponseEntity<FollowResponse> request = restTemplate.exchange("/api/users/" + owner.userId() + "/follow", HttpMethod.POST,
				as(ghost.token(), null), FollowResponse.class);
		assertThat(request.getBody().status()).isEqualTo(FollowStatus.PENDING);

		ResponseEntity<String> pending = restTemplate.exchange("/api/follow-requests", HttpMethod.GET, as(owner.accessToken(), null), String.class);
		assertThat(pending.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(pending.getBody()).doesNotContain("\"followerId\":" + ghost.id());

		jdbc.update("INSERT INTO users (id, username, is_private, role, created_at) VALUES (?, ?, false, 'USER', now())", ghost.id(), "nofk_ghost" + ghost.id());
		pending = restTemplate.exchange("/api/follow-requests", HttpMethod.GET, as(owner.accessToken(), null), String.class);
		assertThat(pending.getBody()).contains("nofk_ghost" + ghost.id());
	}

	@Test
	void meAnswersWithTheEmailAndRoleOfTheTokenEvenForARowWithoutCredentials() {
		Newcomer ghost = newcomer();
		jdbc.update("INSERT INTO users (id, username, is_private, role, created_at) VALUES (?, ?, false, 'USER', now())", ghost.id(), "nofk_me" + ghost.id());

		UserResponse me = restTemplate.exchange("/api/users/me", HttpMethod.GET, as(ghost.token(), null), UserResponse.class).getBody();

		assertThat(me.id()).isEqualTo(ghost.id());
		assertThat(me.username()).isEqualTo("nofk_me" + ghost.id());
		assertThat(me.email()).isEqualTo("newcomer" + ghost.id() + "@example.com");
		assertThat(me.role()).isEqualTo(Role.USER);
	}

	// The writes that used a foreign key to refuse an id that does not exist, where the id comes from the request.

	@Test
	void followingAnUnknownUserIs404AndWritesNothing() {
		AuthResponse follower = register("nofk_f404");

		ResponseEntity<String> response = restTemplate.exchange("/api/users/987654321/follow", HttpMethod.POST, as(follower.accessToken(), null), String.class);

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
		assertThat(countRows("follows", "followee_id", 987654321L)).isZero();
	}

	@Test
	void theFollowListsOfAnUnknownUserAre404() {
		AuthResponse viewer = register("nofk_l404");

		for (String list : new String[] { "followers", "following" }) {
			assertThat(restTemplate.exchange("/api/users/987654321/" + list, HttpMethod.GET, as(viewer.accessToken(), null), String.class)
					.getStatusCode()).as(list).isEqualTo(HttpStatus.NOT_FOUND);
		}
	}

	@Test
	void unfollowingAnUnknownUserIs404() {
		AuthResponse follower = register("nofk_u404");

		assertThat(restTemplate.exchange("/api/users/987654321/follow", HttpMethod.DELETE, as(follower.accessToken(), null), String.class)
				.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
	}

	@Test
	void theProfileOfAnUnknownUserIs404() {
		AuthResponse viewer = register("nofk_p404");

		assertThat(restTemplate.exchange("/api/users/987654321", HttpMethod.GET, as(viewer.accessToken(), null), String.class).getStatusCode())
				.isEqualTo(HttpStatus.NOT_FOUND);
		assertThat(restTemplate.exchange("/api/users/987654321/posts", HttpMethod.GET, as(viewer.accessToken(), null), String.class)
				.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
	}

	@Test
	void likingOrCommentingOnAPostThatDoesNotExistIs404() {
		AuthResponse user = register("nofk_post404");

		assertThat(restTemplate.exchange("/api/posts/987654321/like", HttpMethod.POST, as(user.accessToken(), null), String.class)
				.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
		assertThat(restTemplate.exchange("/api/posts/987654321/comments", HttpMethod.POST, as(user.accessToken(), new CommentRequest("x")), String.class)
				.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
	}

	@Test
	void answeringAFollowRequestThatDoesNotExistIs404() {
		AuthResponse user = register("nofk_req404");

		assertThat(restTemplate.exchange("/api/follow-requests/987654321/approve", HttpMethod.POST, as(user.accessToken(), null), String.class)
				.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
		assertThat(restTemplate.exchange("/api/follow-requests/987654321/reject", HttpMethod.POST, as(user.accessToken(), null), String.class)
				.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
	}

}
