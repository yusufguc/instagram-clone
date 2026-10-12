package com.instaklon;

import com.instaklon.follow.dto.FollowResponse;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.profile.dto.ProfileResponse;
import com.instaklon.profile.dto.Relationship;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import com.instaklon.user.dto.UpdatePrivacyRequest;
import com.instaklon.user.dto.UserSummaryResponse;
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
 * The profile page's data: counts, how the viewer relates to the profile, and the
 * profile's posts (only what the viewer may see). Also unfollowing and user search.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@ActiveProfiles("test")
class ProfileIntegrationTest {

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

	private FollowResponse follow(AuthResponse follower, AuthResponse target) {
		return restTemplate.exchange("/api/users/" + target.userId() + "/follow", HttpMethod.POST, as(follower),
				FollowResponse.class).getBody();
	}

	private void approve(AuthResponse owner, FollowResponse request) {
		restTemplate.exchange("/api/follow-requests/" + request.id() + "/approve", HttpMethod.POST, as(owner), String.class);
	}

	private HttpStatus unfollow(AuthResponse follower, AuthResponse target) {
		return (HttpStatus) restTemplate.exchange("/api/users/" + target.userId() + "/follow", HttpMethod.DELETE,
				as(follower), String.class).getStatusCode();
	}

	private Post post(AuthResponse author, PostStatus status, String caption) {
		return postRepository.save(Post.builder().userId(author.userId()).caption(caption).status(status)
				.mediaKey("m/" + caption).thumbnailKey("t/" + caption).build());
	}

	private ProfileResponse profile(AuthResponse viewer, AuthResponse target) {
		return restTemplate.exchange("/api/users/" + target.userId(), HttpMethod.GET, as(viewer), ProfileResponse.class).getBody();
	}

	private List<String> captions(AuthResponse viewer, AuthResponse target, String query) {
		PostResponse[] posts = restTemplate.exchange("/api/users/" + target.userId() + "/posts" + query, HttpMethod.GET,
				as(viewer), PostResponse[].class).getBody();
		return Arrays.stream(posts).map(PostResponse::caption).toList();
	}

	@Test
	void aProfileCountsAcceptedFollowsOnlyAndNamesTheViewersRelationToIt() {
		AuthResponse owner = register("pf1_owner");
		AuthResponse fan = register("pf1_fan");
		AuthResponse applicant = register("pf1_applicant");
		AuthResponse other = register("pf1_other");
		makePrivate(owner);
		approve(owner, follow(fan, owner));
		follow(applicant, owner); // stays pending
		follow(register("pf1_applicant2"), owner); // so pending (2) differs from accepted (1)
		AuthResponse publicOne = register("pf1_public");
		follow(owner, publicOne);
		AuthResponse closed = register("pf1_closed");
		makePrivate(closed);
		follow(owner, closed); // a request of the owner's own, still pending
		follow(owner, register("pf1_public2"));

		ProfileResponse asOwner = profile(owner, owner);
		assertThat(asOwner.username()).isEqualTo("pf1_owner");
		assertThat(asOwner.privateAccount()).isTrue();
		assertThat(asOwner.followerCount()).isEqualTo(1); // the pending applicant does not count
		assertThat(asOwner.followingCount()).isEqualTo(2); // pf1_public and pf1_public2; the request to a private account does not count
		assertThat(asOwner.relationship()).isEqualTo(Relationship.SELF);

		assertThat(profile(fan, owner).relationship()).isEqualTo(Relationship.FOLLOWING);
		assertThat(profile(applicant, owner).relationship()).isEqualTo(Relationship.REQUESTED);
		assertThat(profile(other, owner).relationship()).isEqualTo(Relationship.NONE);
		assertThat(profile(other, publicOne).relationship()).isEqualTo(Relationship.NONE);
	}

	@Test
	void aPrivateProfileShowsItsPostCountButNoPostsToNonFollowers() {
		AuthResponse owner = register("pf2_owner");
		AuthResponse fan = register("pf2_fan");
		AuthResponse stranger = register("pf2_stranger");
		AuthResponse applicant = register("pf2_applicant");
		post(owner, PostStatus.PUBLISHED, "secret");
		post(owner, PostStatus.PUBLISHED, "secret2");
		post(owner, PostStatus.FLAGGED, "never counted for others");
		makePrivate(owner);
		approve(owner, follow(fan, owner));
		follow(applicant, owner);

		ProfileResponse seenByStranger = profile(stranger, owner);
		assertThat(seenByStranger.canViewPosts()).isFalse();
		assertThat(seenByStranger.postCount()).isEqualTo(2); // the number is public, the photos are not
		assertThat(captions(stranger, owner, "")).isEmpty();
		assertThat(profile(applicant, owner).canViewPosts()).isFalse();
		assertThat(profile(applicant, owner).postCount()).isEqualTo(2);
		assertThat(captions(applicant, owner, "")).isEmpty();

		ProfileResponse seenByFan = profile(fan, owner);
		assertThat(seenByFan.canViewPosts()).isTrue();
		assertThat(seenByFan.postCount()).isEqualTo(2);
		assertThat(captions(fan, owner, "")).containsExactly("secret2", "secret");
	}

	@Test
	void postsComeNewestFirstAndOthersSeeOnlyPublishedOnesWhileTheOwnerSeesAll() {
		AuthResponse owner = register("pf3_owner");
		AuthResponse visitor = register("pf3_visitor");
		post(owner, PostStatus.PUBLISHED, "first");
		post(owner, PostStatus.FLAGGED, "flagged");
		post(owner, PostStatus.REJECTED, "rejected");
		post(owner, PostStatus.PENDING, "pending");
		post(owner, PostStatus.PUBLISHED, "last");

		assertThat(captions(visitor, owner, "")).containsExactly("last", "first");
		assertThat(profile(visitor, owner).postCount()).isEqualTo(2);

		assertThat(captions(owner, owner, "")).containsExactly("last", "pending", "rejected", "flagged", "first");
		assertThat(profile(owner, owner).postCount()).isEqualTo(5);
	}

	@Test
	void theLimitCapsThePostsAndNonsenseLimitsAreClamped() {
		AuthResponse owner = register("pf4_owner");
		for (int i = 0; i < 3; i++) {
			post(owner, PostStatus.PUBLISHED, "p" + i);
		}

		assertThat(captions(owner, owner, "?limit=2")).containsExactly("p2", "p1");
		assertThat(captions(owner, owner, "?limit=0")).hasSize(1);
		assertThat(captions(owner, owner, "?limit=-5")).hasSize(1);
		assertThat(captions(owner, owner, "?limit=100000")).hasSize(3);
	}

	@Test
	void anUnknownUserIsA404ForTheProfileAndItsPosts() {
		AuthResponse viewer = register("pf5_viewer");

		assertThat(restTemplate.exchange("/api/users/999999", HttpMethod.GET, as(viewer), String.class).getStatusCode())
				.isEqualTo(HttpStatus.NOT_FOUND);
		assertThat(restTemplate.exchange("/api/users/999999/posts", HttpMethod.GET, as(viewer), String.class).getStatusCode())
				.isEqualTo(HttpStatus.NOT_FOUND);
	}

	@Test
	void unfollowingEndsTheFollowAndTheAccessItGave() {
		AuthResponse owner = register("pf6_owner");
		AuthResponse fan = register("pf6_fan");
		post(owner, PostStatus.PUBLISHED, "inside");
		makePrivate(owner);
		approve(owner, follow(fan, owner));
		assertThat(captions(fan, owner, "")).containsExactly("inside");

		assertThat(unfollow(fan, owner)).isEqualTo(HttpStatus.NO_CONTENT);

		assertThat(profile(fan, owner).relationship()).isEqualTo(Relationship.NONE);
		assertThat(profile(owner, owner).followerCount()).isZero();
		assertThat(captions(fan, owner, "")).isEmpty();
		// and the way back is open: following again is a fresh request, not a conflict
		assertThat(follow(fan, owner).status().name()).isEqualTo("PENDING");
	}

	@Test
	void aPendingRequestCanBeWithdrawn() {
		AuthResponse owner = register("pf7_owner");
		AuthResponse applicant = register("pf7_applicant");
		makePrivate(owner);
		follow(applicant, owner);

		assertThat(unfollow(applicant, owner)).isEqualTo(HttpStatus.NO_CONTENT);

		assertThat(profile(applicant, owner).relationship()).isEqualTo(Relationship.NONE);
		assertThat(restTemplate.exchange("/api/follow-requests", HttpMethod.GET, as(owner), String.class).getBody())
				.isEqualTo("[]");
	}

	@Test
	void unfollowingSomeoneYouDoNotFollowIsA404() {
		AuthResponse a = register("pf8_a");
		AuthResponse b = register("pf8_b");

		assertThat(unfollow(a, b)).isEqualTo(HttpStatus.NOT_FOUND);
	}

	@Test
	void searchIsCaseInsensitiveCappedAndEmptyForABlankQuery() {
		AuthResponse viewer = register("sr_viewer");
		for (int i = 0; i < 25; i++) {
			register("sr_many" + String.format("%02d", i));
		}

		assertThat(search(viewer, "SR_MANY00")).containsExactly("sr_many00");
		assertThat(search(viewer, "sr_many")).hasSize(20);
		assertThat(search(viewer, "")).isEmpty();
		assertThat(search(viewer, "   ")).isEmpty();
	}

	private List<String> search(AuthResponse viewer, String q) {
		UserSummaryResponse[] found = restTemplate.exchange("/api/users/search?q={q}", HttpMethod.GET, as(viewer),
				UserSummaryResponse[].class, q).getBody();
		return Arrays.stream(found).map(UserSummaryResponse::username).toList();
	}

}
