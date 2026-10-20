package com.instaklon;

import com.instaklon.engagement.dto.CommentRequest;
import com.instaklon.notification.NotificationRepository;
import com.instaklon.outbox.OutboxRelay;
import com.instaklon.outbox.OutboxRepository;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import jakarta.persistence.EntityManagerFactory;
import org.awaitility.Awaitility;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Post cards (feed, discover, single post) carry the author's name, like and
 * comment counts and whether the viewer liked them, and building them costs a
 * fixed number of queries however many posts there are.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@AutoConfigureTestRestTemplate
@ActiveProfiles("test")
class PostEnrichmentIntegrationTest {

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

	@Autowired
	NotificationRepository notificationRepository;

	@Autowired
	OutboxRepository outboxRepository;

	@Autowired
	OutboxRelay outboxRelay;

	@Autowired
	EntityManagerFactory entityManagerFactory;

	private AuthResponse register(String username) {
		return restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest(username, username + "@example.com", "password123"), AuthResponse.class).getBody();
	}

	private HttpEntity<Void> as(AuthResponse who) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(who.accessToken());
		return new HttpEntity<>(headers);
	}

	private <B> HttpEntity<B> as(AuthResponse who, B body) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(who.accessToken());
		return new HttpEntity<>(body, headers);
	}

	private Post publishedPost(AuthResponse author, String caption) {
		return postRepository.save(Post.builder().userId(author.userId()).caption(caption)
				.status(PostStatus.PUBLISHED).build());
	}

	private void follow(AuthResponse follower, AuthResponse followee) {
		restTemplate.exchange("/api/users/" + followee.userId() + "/follow", HttpMethod.POST, as(follower), String.class);
	}

	private void like(AuthResponse who, Post post) {
		restTemplate.exchange("/api/posts/" + post.getId() + "/like", HttpMethod.POST, as(who), String.class);
	}

	private void comment(AuthResponse who, Post post, String body) {
		restTemplate.exchange("/api/posts/" + post.getId() + "/comments", HttpMethod.POST,
				as(who, new CommentRequest(body)), String.class);
	}

	private List<PostResponse> feed(AuthResponse who) {
		return Arrays.asList(restTemplate.exchange("/api/feed", HttpMethod.GET, as(who), PostResponse[].class).getBody());
	}

	private List<PostResponse> discover(AuthResponse who) {
		return Arrays.asList(restTemplate.exchange("/api/discover", HttpMethod.GET, as(who), PostResponse[].class).getBody());
	}

	private PostResponse byId(AuthResponse who, Post post) {
		return restTemplate.exchange("/api/posts/" + post.getId(), HttpMethod.GET, as(who), PostResponse.class).getBody();
	}

	@Test
	void feedCardsCarryAuthorCountsAndWhetherTheViewerLikedIt() {
		AuthResponse alice = register("enr_alice");
		AuthResponse bob = register("enr_bob");
		AuthResponse carol = register("enr_carol");
		AuthResponse dave = register("enr_dave");
		Post post = publishedPost(alice, "hello");
		follow(bob, alice);
		follow(dave, alice);
		like(bob, post);
		like(carol, post);
		comment(carol, post, "nice");
		comment(dave, post, "wow");
		comment(bob, post, "agreed");

		PostResponse seenByBob = feed(bob).get(0);
		assertThat(seenByBob.id()).isEqualTo(post.getId());
		assertThat(seenByBob.authorUsername()).isEqualTo("enr_alice");
		assertThat(seenByBob.userId()).isEqualTo(alice.userId());
		// different on purpose: equal counts would hide a likes/comments mix-up
		assertThat(seenByBob.likeCount()).isEqualTo(2);
		assertThat(seenByBob.commentCount()).isEqualTo(3);
		assertThat(seenByBob.likedByMe()).isTrue();

		PostResponse seenByDave = feed(dave).get(0);
		assertThat(seenByDave.likeCount()).isEqualTo(2);
		assertThat(seenByDave.likedByMe()).isFalse();
	}

	@Test
	void discoverAndSinglePostAreEnrichedPerViewerToo() {
		AuthResponse alice = register("enr2_alice");
		AuthResponse bob = register("enr2_bob");
		AuthResponse eve = register("enr2_eve");
		Post post = publishedPost(alice, "trending");
		like(bob, post);
		comment(bob, post, "first");
		comment(eve, post, "second");

		PostResponse discoveredByBob = discover(bob).stream().filter(p -> p.id().equals(post.getId())).findFirst().orElseThrow();
		assertThat(discoveredByBob.likedByMe()).isTrue();
		assertThat(discoveredByBob.likeCount()).isEqualTo(1);
		assertThat(discoveredByBob.authorUsername()).isEqualTo("enr2_alice");

		PostResponse discoveredByEve = discover(eve).stream().filter(p -> p.id().equals(post.getId())).findFirst().orElseThrow();
		assertThat(discoveredByEve.likedByMe()).isFalse();

		PostResponse single = byId(bob, post);
		assertThat(single.likedByMe()).isTrue();
		assertThat(single.commentCount()).isEqualTo(2);
		assertThat(single.likeCount()).isEqualTo(1);
		assertThat(byId(eve, post).likedByMe()).isFalse();
	}

	@Test
	void aPostNobodyTouchedHasZeroCountsAndNoImage() {
		AuthResponse alice = register("enr3_alice");
		AuthResponse bob = register("enr3_bob");
		Post post = publishedPost(alice, "quiet");
		follow(bob, alice);

		PostResponse card = feed(bob).get(0);

		assertThat(card.likeCount()).isZero();
		assertThat(card.commentCount()).isZero();
		assertThat(card.likedByMe()).isFalse();
		assertThat(card.imageUrl()).isNull();
		assertThat(byId(bob, post).likeCount()).isZero();

		// absent, not "imageUrl": null, so the generated optional type is accurate
		String rawJson = restTemplate.exchange("/api/feed", HttpMethod.GET, as(bob), String.class).getBody();
		assertThat(rawJson).doesNotContain("imageUrl").doesNotContain("thumbnailUrl");
	}

	@Test
	void unlikingIsReflectedInTheCard() {
		AuthResponse alice = register("enr4_alice");
		AuthResponse bob = register("enr4_bob");
		AuthResponse carol = register("enr4_carol");
		Post post = publishedPost(alice, "toggle");
		follow(bob, alice);
		like(bob, post);
		like(carol, post);
		restTemplate.exchange("/api/posts/" + post.getId() + "/like", HttpMethod.DELETE, as(bob), String.class);

		PostResponse card = feed(bob).get(0);

		assertThat(card.likeCount()).isEqualTo(1);
		assertThat(card.likedByMe()).isFalse();
	}

	@Test
	void aPostWhoseLastLikeWasTakenBackLeavesDiscover() {
		AuthResponse alice = register("enr6_alice");
		AuthResponse bob = register("enr6_bob");
		AuthResponse carol = register("enr6_carol");
		Post kept = publishedPost(alice, "keeps one like");
		Post dropped = publishedPost(alice, "loses its only like");
		like(bob, kept);
		like(carol, kept);
		like(bob, dropped);
		assertThat(discover(bob)).extracting(PostResponse::id).contains(kept.getId(), dropped.getId());

		restTemplate.exchange("/api/posts/" + dropped.getId() + "/like", HttpMethod.DELETE, as(bob), String.class);
		restTemplate.exchange("/api/posts/" + kept.getId() + "/like", HttpMethod.DELETE, as(carol), String.class);

		assertThat(discover(bob)).extracting(PostResponse::id).contains(kept.getId()).doesNotContain(dropped.getId());
	}

	// Hibernate's statistics count every thread's statements, so this test must not share the database with any
	// background work while it measures: the outbox relay (its polling and its "sent" bookkeeping are statements
	// too) and the notification consumer (it inserts what the relay delivered). So first let everything already
	// queued go out and be consumed, then stop the relay; with it stopped nothing new leaves the outbox.
	private void quiesceBackgroundWork() throws InterruptedException {
		Awaitility.await().atMost(Duration.ofSeconds(60)).untilAsserted(() ->
				assertThat(outboxRepository.findAll().stream().filter(e -> e.getSentAt() == null && e.getFailedAt() == null)).isEmpty());
		outboxRelay.stop();
		long previous = -1;
		int steady = 0;
		long deadline = System.currentTimeMillis() + 30_000;
		while (steady < 4 && System.currentTimeMillis() < deadline) {
			long now = notificationRepository.count();
			steady = now == previous ? steady + 1 : 0;
			previous = now;
			Thread.sleep(500);
		}
		assertThat(steady).as("the notification consumer went quiet").isGreaterThanOrEqualTo(4);
	}

	// The guard against N+1: the number of SQL statements for a feed must not
	// depend on how many posts it holds.
	@Test
	void feedCostsTheSameNumberOfQueriesForTwoPostsAndForTwelve() throws InterruptedException {
		AuthResponse viewer = register("enr5_viewer");
		List<AuthResponse> authors = List.of(register("enr5_a1"), register("enr5_a2"), register("enr5_a3"));
		authors.forEach((author) -> follow(viewer, author));
		Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();

		publishedPost(authors.get(0), "p1");
		publishedPost(authors.get(1), "p2");
		feed(viewer); // warm-up: the first authenticated call fills the user cache
		quiesceBackgroundWork();
		long withTwoPosts;
		long withTwelvePosts;
		try {
			statistics.clear();
			assertThat(feed(viewer)).hasSize(2);
			withTwoPosts = statistics.getPrepareStatementCount();

			for (int i = 0; i < 10; i++) {
				Post post = publishedPost(authors.get(i % 3), "more " + i);
				like(viewer, post);
				comment(viewer, post, "c" + i);
			}
			feed(viewer);
			statistics.clear();
			assertThat(feed(viewer)).hasSize(12);
			withTwelvePosts = statistics.getPrepareStatementCount();
		}
		finally {
			outboxRelay.start(); // the events queued meanwhile go out now, for the tests that follow
		}

		assertThat(withTwoPosts).as("statistics are actually collecting").isPositive();
		assertThat(withTwelvePosts).isEqualTo(withTwoPosts);
	}

}
