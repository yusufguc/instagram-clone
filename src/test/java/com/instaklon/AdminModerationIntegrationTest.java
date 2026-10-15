package com.instaklon;

import com.instaklon.moderation.ModerationDecision;
import com.instaklon.moderation.ModerationDecisionRepository;
import com.instaklon.moderation.dto.FlaggedCountResponse;
import com.instaklon.notification.NotificationType;
import com.instaklon.notification.dto.NotificationResponse;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.user.Role;
import com.instaklon.user.UserRepository;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import com.instaklon.user.dto.UpdatePrivacyRequest;
import com.instaklon.user.dto.UserResponse;
import org.awaitility.Awaitility;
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

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The admin review queue for posts the NSFW check could not decide on (FLAGGED): only admins
 * reach it, a decision is made at most once, and every decision is recorded.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@ActiveProfiles("test")
class AdminModerationIntegrationTest {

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
	UserRepository userRepository;

	@Autowired
	ModerationDecisionRepository decisionRepository;

	private AuthResponse register(String username) {
		return restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest(username, username + "@example.com", "password123"), AuthResponse.class).getBody();
	}

	// Promoted before its first authenticated request: the user lookup is cached for a minute,
	// so a role change after that would not be seen at once.
	private AuthResponse registerAdmin(String username) {
		AuthResponse admin = register(username);
		var user = userRepository.findById(admin.userId()).orElseThrow();
		user.setRole(Role.ADMIN);
		userRepository.save(user);
		return admin;
	}

	private <B> HttpEntity<B> as(AuthResponse who, B body) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(who.accessToken());
		return new HttpEntity<>(body, headers);
	}

	private HttpEntity<Void> as(AuthResponse who) {
		return as(who, null);
	}

	private Post post(AuthResponse author, PostStatus status, String caption) {
		return postRepository.save(Post.builder().userId(author.userId()).caption(caption).status(status)
				.mediaKey("m/" + caption).thumbnailKey("t/" + caption).build());
	}

	private HttpStatus status(AuthResponse who, HttpMethod method, String url) {
		return (HttpStatus) restTemplate.exchange(url, method, as(who), String.class).getStatusCode();
	}

	private HttpStatus approve(AuthResponse who, Post post) {
		return status(who, HttpMethod.POST, "/api/admin/moderation/posts/" + post.getId() + "/approve");
	}

	private HttpStatus reject(AuthResponse who, Post post) {
		return status(who, HttpMethod.POST, "/api/admin/moderation/posts/" + post.getId() + "/reject");
	}

	private List<PostResponse> queue(AuthResponse admin) {
		return Arrays.asList(restTemplate.exchange("/api/admin/moderation/flagged?limit=100", HttpMethod.GET, as(admin),
				PostResponse[].class).getBody());
	}

	private List<String> queueCaptions(AuthResponse admin) {
		return queue(admin).stream().map(PostResponse::caption).toList();
	}

	private PostStatus statusOf(Post post) {
		return postRepository.findById(post.getId()).orElseThrow().getStatus();
	}

	private List<NotificationResponse> notifications(AuthResponse who) {
		return Arrays.asList(restTemplate.exchange("/api/notifications", HttpMethod.GET, as(who),
				NotificationResponse[].class).getBody());
	}

	@Test
	void theRoleIsReportedOnTheCurrentUser() {
		AuthResponse admin = registerAdmin("adm1_admin");
		AuthResponse user = register("adm1_user");

		assertThat(restTemplate.exchange("/api/users/me", HttpMethod.GET, as(admin), UserResponse.class).getBody().role())
				.isEqualTo(Role.ADMIN);
		assertThat(restTemplate.exchange("/api/users/me", HttpMethod.GET, as(user), UserResponse.class).getBody().role())
				.isEqualTo(Role.USER);
	}

	@Test
	void everyAdminEndpointRefusesAnonymousCallersAndOrdinaryUsers() {
		AuthResponse user = register("adm2_user");
		AuthResponse author = register("adm2_author");
		Post flagged = post(author, PostStatus.FLAGGED, "adm2 flagged");
		String base = "/api/admin/moderation";

		assertThat(restTemplate.getForEntity(base + "/flagged", String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
		assertThat(restTemplate.postForEntity(base + "/posts/" + flagged.getId() + "/approve", null, String.class).getStatusCode())
				.isEqualTo(HttpStatus.UNAUTHORIZED);

		assertThat(status(user, HttpMethod.GET, base + "/flagged")).isEqualTo(HttpStatus.FORBIDDEN);
		assertThat(status(user, HttpMethod.GET, base + "/flagged/count")).isEqualTo(HttpStatus.FORBIDDEN);
		assertThat(approve(user, flagged)).isEqualTo(HttpStatus.FORBIDDEN);
		assertThat(reject(user, flagged)).isEqualTo(HttpStatus.FORBIDDEN);

		assertThat(statusOf(flagged)).isEqualTo(PostStatus.FLAGGED);
		assertThat(decisionRepository.findAll()).noneMatch(d -> d.getPostId().equals(flagged.getId()));
	}

	@Test
	void theQueueHoldsOnlyFlaggedPostsOldestFirstEvenFromPrivateAccounts() {
		AuthResponse admin = registerAdmin("adm3_admin");
		AuthResponse author = register("adm3_author");
		AuthResponse privateAuthor = register("adm3_private");
		restTemplate.exchange("/api/users/me/privacy", HttpMethod.PATCH, as(privateAuthor, new UpdatePrivacyRequest(true)), String.class);
		post(author, PostStatus.FLAGGED, "adm3 first");
		post(author, PostStatus.PUBLISHED, "adm3 published");
		post(author, PostStatus.REJECTED, "adm3 rejected");
		post(author, PostStatus.PENDING, "adm3 pending");
		post(privateAuthor, PostStatus.FLAGGED, "adm3 second");

		List<String> mine = queueCaptions(admin).stream().filter(c -> c.startsWith("adm3")).toList();

		assertThat(mine).containsExactly("adm3 first", "adm3 second");
		PostResponse first = queue(admin).stream().filter(p -> p.caption().equals("adm3 first")).findFirst().orElseThrow();
		assertThat(first.authorUsername()).isEqualTo("adm3_author");
		assertThat(first.imageUrl()).isNotBlank();
		assertThat(first.status()).isEqualTo(PostStatus.FLAGGED);
	}

	@Test
	void theCountMatchesTheQueue() {
		AuthResponse admin = registerAdmin("adm4_admin");
		AuthResponse author = register("adm4_author");
		long before = restTemplate.exchange("/api/admin/moderation/flagged/count", HttpMethod.GET, as(admin),
				FlaggedCountResponse.class).getBody().count();
		post(author, PostStatus.FLAGGED, "adm4 a");
		post(author, PostStatus.FLAGGED, "adm4 b");
		post(author, PostStatus.PUBLISHED, "adm4 c");

		long after = restTemplate.exchange("/api/admin/moderation/flagged/count", HttpMethod.GET, as(admin),
				FlaggedCountResponse.class).getBody().count();

		assertThat(after - before).isEqualTo(2);
		assertThat(after).isEqualTo(queue(admin).size());
	}

	@Test
	void approvingPublishesThePostSilentlyAndRecordsWhoDecided() {
		AuthResponse admin = registerAdmin("adm5_admin");
		AuthResponse author = register("adm5_author");
		AuthResponse stranger = register("adm5_stranger");
		Post flagged = post(author, PostStatus.FLAGGED, "adm5 flagged");
		assertThat(status(stranger, HttpMethod.GET, "/api/posts/" + flagged.getId())).isEqualTo(HttpStatus.NOT_FOUND);

		assertThat(approve(admin, flagged)).isEqualTo(HttpStatus.NO_CONTENT);

		assertThat(statusOf(flagged)).isEqualTo(PostStatus.PUBLISHED);
		assertThat(status(stranger, HttpMethod.GET, "/api/posts/" + flagged.getId())).isEqualTo(HttpStatus.OK);
		assertThat(queueCaptions(admin)).doesNotContain("adm5 flagged");
		ModerationDecision decision = decisionRepository.findAll().stream()
				.filter(d -> d.getPostId().equals(flagged.getId())).findFirst().orElseThrow();
		assertThat(decision.getAdminUserId()).isEqualTo(admin.userId());
		assertThat(decision.getDecision()).isEqualTo(ModerationDecision.Decision.APPROVED);
		// PUBLISHED is the expected outcome, so the author is not told
		Awaitility.await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() ->
				assertThat(notifications(author)).isEmpty());
	}

	@Test
	void rejectingTakesThePostDownAndTellsTheAuthor() {
		AuthResponse admin = registerAdmin("adm6_admin");
		AuthResponse author = register("adm6_author");
		AuthResponse stranger = register("adm6_stranger");
		Post flagged = post(author, PostStatus.FLAGGED, "adm6 flagged");

		assertThat(reject(admin, flagged)).isEqualTo(HttpStatus.NO_CONTENT);

		assertThat(statusOf(flagged)).isEqualTo(PostStatus.REJECTED);
		assertThat(status(stranger, HttpMethod.GET, "/api/posts/" + flagged.getId())).isEqualTo(HttpStatus.NOT_FOUND);
		assertThat(queueCaptions(admin)).doesNotContain("adm6 flagged");
		Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
				assertThat(notifications(author)).anyMatch(n -> n.type() == NotificationType.POST_REJECTED
						&& flagged.getId().equals(n.postId())));
		ModerationDecision decision = decisionRepository.findAll().stream()
				.filter(d -> d.getPostId().equals(flagged.getId())).findFirst().orElseThrow();
		assertThat(decision.getDecision()).isEqualTo(ModerationDecision.Decision.REJECTED);
		assertThat(decision.getAdminUserId()).isEqualTo(admin.userId());
	}

	@Test
	void aPostThatIsNotAwaitingReviewCannotBeDecided() {
		AuthResponse admin = registerAdmin("adm7_admin");
		AuthResponse author = register("adm7_author");
		Post published = post(author, PostStatus.PUBLISHED, "adm7 published");
		Post rejected = post(author, PostStatus.REJECTED, "adm7 rejected");
		Post pending = post(author, PostStatus.PENDING, "adm7 pending");
		Post flagged = post(author, PostStatus.FLAGGED, "adm7 flagged");

		for (Post post : List.of(published, rejected, pending)) {
			PostStatus before = statusOf(post);
			assertThat(approve(admin, post)).as("approve " + before).isEqualTo(HttpStatus.CONFLICT);
			assertThat(reject(admin, post)).as("reject " + before).isEqualTo(HttpStatus.CONFLICT);
			assertThat(statusOf(post)).isEqualTo(before);
		}
		assertThat(status(admin, HttpMethod.POST, "/api/admin/moderation/posts/999999/approve")).isEqualTo(HttpStatus.NOT_FOUND);

		// and a decision, once made, is final
		assertThat(approve(admin, flagged)).isEqualTo(HttpStatus.NO_CONTENT);
		assertThat(reject(admin, flagged)).isEqualTo(HttpStatus.CONFLICT);
		assertThat(approve(admin, flagged)).isEqualTo(HttpStatus.CONFLICT);
		assertThat(statusOf(flagged)).isEqualTo(PostStatus.PUBLISHED);
		assertThat(decisionRepository.findAll().stream().filter(d -> d.getPostId().equals(flagged.getId()))).hasSize(1);
		assertThat(decisionRepository.findAll()).noneMatch(d -> d.getPostId().equals(published.getId()));
	}

	@Test
	void twoAdminsDecidingTogetherCannotBothWin() throws Exception {
		AuthResponse adminOne = registerAdmin("adm8_admin1");
		AuthResponse adminTwo = registerAdmin("adm8_admin2");
		AuthResponse author = register("adm8_author");
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			for (int round = 0; round < 5; round++) {
				Post flagged = post(author, PostStatus.FLAGGED, "adm8 race " + round);
				CountDownLatch go = new CountDownLatch(1);
				Callable<HttpStatus> approveTask = () -> {
					go.await();
					return approve(adminOne, flagged);
				};
				Callable<HttpStatus> rejectTask = () -> {
					go.await();
					return reject(adminTwo, flagged);
				};
				Future<HttpStatus> a = pool.submit(approveTask);
				Future<HttpStatus> b = pool.submit(rejectTask);
				go.countDown();

				List<HttpStatus> results = List.of(a.get(), b.get());
				assertThat(results).as("round " + round).containsExactlyInAnyOrder(HttpStatus.NO_CONTENT, HttpStatus.CONFLICT);
				assertThat(decisionRepository.findAll().stream().filter(d -> d.getPostId().equals(flagged.getId())))
						.as("one decision recorded in round " + round).hasSize(1);
			}
		}
		finally {
			pool.shutdownNow();
		}
	}

}
