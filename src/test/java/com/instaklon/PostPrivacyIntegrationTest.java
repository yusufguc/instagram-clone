package com.instaklon;

import com.instaklon.engagement.dto.CommentRequest;
import com.instaklon.follow.dto.FollowResponse;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import com.instaklon.user.dto.UpdatePrivacyRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Who may see, like and comment on a post: its author; and everyone else only if it is
 * published and its author's account is public or they follow it (accepted). Someone
 * who may not gets a 404, the same answer as for a post that does not exist.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@ActiveProfiles("test")
class PostPrivacyIntegrationTest {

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

	private AuthResponse register(String username) {
		return restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest(username, username + "@example.com", "password123"), AuthResponse.class).getBody();
	}

	private <B> HttpEntity<B> as(AuthResponse who, B body) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(who.accessToken());
		return new HttpEntity<>(body, headers);
	}

	private HttpEntity<Void> as(AuthResponse who) {
		return as(who, null);
	}

	private void makePrivate(AuthResponse who) {
		restTemplate.exchange("/api/users/me/privacy", HttpMethod.PATCH, as(who, new UpdatePrivacyRequest(true)), String.class);
	}

	private void followAndGetApproved(AuthResponse follower, AuthResponse privateAuthor) {
		FollowResponse request = restTemplate.exchange("/api/users/" + privateAuthor.userId() + "/follow", HttpMethod.POST,
				as(follower), FollowResponse.class).getBody();
		restTemplate.exchange("/api/follow-requests/" + request.id() + "/approve", HttpMethod.POST, as(privateAuthor), String.class);
	}

	private Post post(AuthResponse author, PostStatus status, String caption) {
		return postRepository.save(Post.builder().userId(author.userId()).caption(caption).status(status).build());
	}

	private HttpStatus get(AuthResponse who, Post post) {
		return (HttpStatus) restTemplate.exchange("/api/posts/" + post.getId(), HttpMethod.GET, as(who), String.class).getStatusCode();
	}

	private HttpStatus like(AuthResponse who, Post post) {
		return (HttpStatus) restTemplate.exchange("/api/posts/" + post.getId() + "/like", HttpMethod.POST, as(who), String.class).getStatusCode();
	}

	private HttpStatus comment(AuthResponse who, Post post) {
		return (HttpStatus) restTemplate.exchange("/api/posts/" + post.getId() + "/comments", HttpMethod.POST,
				as(who, new CommentRequest("hi")), String.class).getStatusCode();
	}

	private HttpStatus listComments(AuthResponse who, Post post) {
		return (HttpStatus) restTemplate.exchange("/api/posts/" + post.getId() + "/comments", HttpMethod.GET, as(who), String.class).getStatusCode();
	}

	private List<Long> discoverIds(AuthResponse who, int limit) {
		PostResponse[] cards = restTemplate.exchange("/api/discover?limit=" + limit, HttpMethod.GET, as(who), PostResponse[].class).getBody();
		return Arrays.stream(cards).map(PostResponse::id).toList();
	}

	private List<Long> feedIds(AuthResponse who) {
		PostResponse[] cards = restTemplate.exchange("/api/feed", HttpMethod.GET, as(who), PostResponse[].class).getBody();
		return Arrays.stream(cards).map(PostResponse::id).toList();
	}

	@Test
	void aPrivateAccountsPostIsSeenOnlyByItsOwnerAndApprovedFollowers() {
		AuthResponse owner = register("pv1_owner");
		AuthResponse insider = register("pv1_insider");
		AuthResponse applicant = register("pv1_applicant");
		AuthResponse stranger = register("pv1_stranger");
		makePrivate(owner);
		followAndGetApproved(insider, owner);
		restTemplate.exchange("/api/users/" + owner.userId() + "/follow", HttpMethod.POST, as(applicant), String.class); // stays pending
		Post post = post(owner, PostStatus.PUBLISHED, "for followers only");

		assertThat(get(owner, post)).isEqualTo(HttpStatus.OK);
		assertThat(get(insider, post)).isEqualTo(HttpStatus.OK);
		assertThat(get(applicant, post)).as("a pending request is not a follow").isEqualTo(HttpStatus.NOT_FOUND);
		assertThat(get(stranger, post)).isEqualTo(HttpStatus.NOT_FOUND);
	}

	@Test
	void aStrangerCannotLikeCommentOnOrReadTheCommentsOfAPrivatePost() {
		AuthResponse owner = register("pv2_owner");
		AuthResponse insider = register("pv2_insider");
		AuthResponse stranger = register("pv2_stranger");
		makePrivate(owner);
		followAndGetApproved(insider, owner);
		Post post = post(owner, PostStatus.PUBLISHED, "private");

		assertThat(like(stranger, post)).isEqualTo(HttpStatus.NOT_FOUND);
		assertThat(comment(stranger, post)).isEqualTo(HttpStatus.NOT_FOUND);
		assertThat(listComments(stranger, post)).isEqualTo(HttpStatus.NOT_FOUND);

		assertThat(like(insider, post)).isEqualTo(HttpStatus.OK);
		assertThat(comment(insider, post)).isEqualTo(HttpStatus.CREATED);
		assertThat(listComments(insider, post)).isEqualTo(HttpStatus.OK);
		PostResponse seenByOwner = restTemplate.exchange("/api/posts/" + post.getId(), HttpMethod.GET, as(owner), PostResponse.class).getBody();
		assertThat(seenByOwner.likeCount()).as("the stranger's attempt left no like behind").isEqualTo(1);
		assertThat(seenByOwner.commentCount()).isEqualTo(1);
	}

	@Test
	void discoverHidesPrivatePostsFromPeopleWhoCannotSeeThem() {
		AuthResponse owner = register("pv3_owner");
		AuthResponse insider = register("pv3_insider");
		AuthResponse stranger = register("pv3_stranger");
		makePrivate(owner);
		followAndGetApproved(insider, owner);
		Post secret = post(owner, PostStatus.PUBLISHED, "secret");
		Post open = post(register("pv3_public"), PostStatus.PUBLISHED, "open");
		like(insider, secret);
		like(stranger, open);

		assertThat(discoverIds(stranger, 20)).contains(open.getId()).doesNotContain(secret.getId());
		assertThat(discoverIds(insider, 20)).contains(open.getId(), secret.getId());
		assertThat(discoverIds(owner, 20)).contains(secret.getId());
	}

	@Test
	void discoverStillFillsItsLimitWhenTheMostLikedPostsAreHidden() {
		AuthResponse owner = register("pv4_owner");
		AuthResponse insider = register("pv4_insider");
		AuthResponse stranger = register("pv4_stranger");
		makePrivate(owner);
		followAndGetApproved(insider, owner);
		for (int i = 0; i < 3; i++) {
			Post secret = post(owner, PostStatus.PUBLISHED, "secret " + i);
			like(insider, secret);
			like(owner, secret);
		}
		AuthResponse publicAuthor = register("pv4_public");
		Post open1 = post(publicAuthor, PostStatus.PUBLISHED, "open 1");
		Post open2 = post(publicAuthor, PostStatus.PUBLISHED, "open 2");
		like(stranger, open1);
		like(stranger, open2);

		assertThat(discoverIds(stranger, 2)).containsExactlyInAnyOrder(open1.getId(), open2.getId());
	}

	@Test
	void aPostThatIsNotPublishedIsSeenByItsAuthorOnly() {
		AuthResponse author = register("pv5_author");
		AuthResponse stranger = register("pv5_stranger");
		for (PostStatus status : List.of(PostStatus.PENDING, PostStatus.FLAGGED, PostStatus.REJECTED)) {
			Post post = post(author, status, status.name().toLowerCase());

			assertThat(get(author, post)).as(status + " visible to its author").isEqualTo(HttpStatus.OK);
			assertThat(get(stranger, post)).as(status + " hidden from others").isEqualTo(HttpStatus.NOT_FOUND);
			assertThat(like(stranger, post)).isEqualTo(HttpStatus.NOT_FOUND);
			assertThat(comment(stranger, post)).isEqualTo(HttpStatus.NOT_FOUND);
			assertThat(listComments(stranger, post)).isEqualTo(HttpStatus.NOT_FOUND);
			assertThat(like(author, post)).as("the author still gets the 'not published' answer").isEqualTo(HttpStatus.BAD_REQUEST);
		}
	}

	@Test
	void followingSurvivesTheAuthorGoingPrivateButStrangersLoseAccess() {
		AuthResponse author = register("pv6_author");
		AuthResponse follower = register("pv6_follower");
		AuthResponse onlyLiked = register("pv6_onlyliked");
		restTemplate.exchange("/api/users/" + author.userId() + "/follow", HttpMethod.POST, as(follower), String.class);
		Post post = post(author, PostStatus.PUBLISHED, "was public");
		assertThat(like(onlyLiked, post)).isEqualTo(HttpStatus.OK);

		makePrivate(author);

		assertThat(get(follower, post)).as("an existing follow carries over").isEqualTo(HttpStatus.OK);
		assertThat(feedIds(follower)).contains(post.getId());
		assertThat(get(onlyLiked, post)).as("a stranger who liked it earlier loses access").isEqualTo(HttpStatus.NOT_FOUND);
	}

	@Test
	void aHiddenPostLooksExactlyLikeOneThatDoesNotExist() {
		AuthResponse owner = register("pv7_owner");
		AuthResponse stranger = register("pv7_stranger");
		makePrivate(owner);
		Post hidden = post(owner, PostStatus.PUBLISHED, "hidden");

		ResponseEntity<String> forbidden = restTemplate.exchange("/api/posts/" + hidden.getId(), HttpMethod.GET, as(stranger), String.class);
		ResponseEntity<String> missing = restTemplate.exchange("/api/posts/999999", HttpMethod.GET, as(stranger), String.class);

		assertThat(forbidden.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND).isEqualTo(missing.getStatusCode());
		assertThat(forbidden.getBody()).startsWith("{\"error\":\"post not found: ");
		assertThat(missing.getBody()).startsWith("{\"error\":\"post not found: ");
	}

}
