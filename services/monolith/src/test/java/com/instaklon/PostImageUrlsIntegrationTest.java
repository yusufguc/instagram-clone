package com.instaklon;

import com.instaklon.media.MediaServiceClient;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.grpc.Status;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The addresses of a page's images come from media-service (ADR-0014): the real gRPC client against a fake server that
 * records the requests reaching it. What matters here is that a page costs one call, and that when media-service is not
 * there the page is still answered, only without images.
 */
class PostImageUrlsIntegrationTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	PostRepository postRepository;

	@Autowired
	MediaServiceClient mediaUrls;

	@Autowired
	MeterRegistry metrics;

	@BeforeEach
	void startFromAHealthyMediaService() {
		media.reset();
		mediaUrls.breaker().reset();
	}

	@AfterEach
	void leaveAHealthyMediaService() {
		media.reset();
		mediaUrls.breaker().reset();
	}

	private double skipped() {
		return metrics.counter("instaklon.posts.images_skipped", "reason", "media_unavailable").count();
	}

	private AuthResponse register(String username) {
		return restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest(username, username + "@example.com", "password123"), AuthResponse.class).getBody();
	}

	private HttpEntity<Void> as(AuthResponse who) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(who.accessToken());
		return new HttpEntity<>(headers);
	}

	private Post publishedPostWithImage(AuthResponse author, String caption) {
		String key = "posts/" + UUID.randomUUID() + ".png";
		return postRepository.save(Post.builder().userId(author.userId()).caption(caption).status(PostStatus.PUBLISHED)
				.mediaKey(key).thumbnailKey(key + ".thumb.jpg").build());
	}

	private Post publishedPostWithoutImage(AuthResponse author, String caption) {
		return postRepository.save(Post.builder().userId(author.userId()).caption(caption).status(PostStatus.PUBLISHED).build());
	}

	private void follow(AuthResponse follower, AuthResponse followee) {
		restTemplate.exchange("/api/users/" + followee.userId() + "/follow", HttpMethod.POST, as(follower), String.class);
	}

	private List<PostResponse> feed(AuthResponse who) {
		return Arrays.asList(restTemplate.exchange("/api/feed", HttpMethod.GET, as(who), PostResponse[].class).getBody());
	}

	@Test
	void aPageOfPostsCostsOneCallThatCarriesEveryPhotoAndThumbnailKey() {
		AuthResponse alice = register("img1_alice");
		AuthResponse bob = register("img1_bob");
		Post first = publishedPostWithImage(alice, "first");
		Post second = publishedPostWithImage(alice, "second");
		Post third = publishedPostWithImage(alice, "third");
		follow(bob, alice);

		List<PostResponse> cards = feed(bob);

		assertThat(media.signedUrlsCalls.get()).isEqualTo(1);
		List<String> expectedKeys = new ArrayList<>();
		for (Post post : List.of(first, second, third)) {
			expectedKeys.add(post.getMediaKey());
			expectedKeys.add(post.getThumbnailKey());
		}
		assertThat(media.requestedKeys.get(0)).containsExactlyInAnyOrderElementsOf(expectedKeys);
		assertThat(cards).hasSize(3);
		for (PostResponse card : cards) {
			Post post = List.of(first, second, third).stream().filter(p -> p.getId().equals(card.id())).findFirst().orElseThrow();
			assertThat(card.imageUrl()).isEqualTo(FakeMediaServer.urlFor(post.getMediaKey()));
			assertThat(card.thumbnailUrl()).isEqualTo(FakeMediaServer.urlFor(post.getThumbnailKey()));
		}
	}

	@Test
	void aPageWithoutAnyImageMakesNoCall() {
		AuthResponse alice = register("img2_alice");
		AuthResponse bob = register("img2_bob");
		publishedPostWithoutImage(alice, "text only");
		follow(bob, alice);

		List<PostResponse> cards = feed(bob);

		assertThat(cards).hasSize(1);
		assertThat(cards.get(0).imageUrl()).isNull();
		assertThat(media.signedUrlsCalls.get()).isZero();
	}

	@Test
	void aSinglePostAndAProfilePageAskForTheirImagesTheSameWay() {
		AuthResponse alice = register("img3_alice");
		Post post = publishedPostWithImage(alice, "mine");

		PostResponse single = restTemplate.exchange("/api/posts/" + post.getId(), HttpMethod.GET, as(alice), PostResponse.class).getBody();

		assertThat(single.imageUrl()).isEqualTo(FakeMediaServer.urlFor(post.getMediaKey()));
		assertThat(media.signedUrlsCalls.get()).isEqualTo(1);
		assertThat(media.requestedKeys.get(0)).containsExactlyInAnyOrder(post.getMediaKey(), post.getThumbnailKey());
	}

	@Test
	void whenMediaServiceIsUnavailableThePageIsAnsweredWithoutImagesAndTheCounterGoesUp() {
		AuthResponse alice = register("img4_alice");
		AuthResponse bob = register("img4_bob");
		publishedPostWithImage(alice, "no picture today");
		follow(bob, alice);
		media.failWith = Status.UNAVAILABLE;
		double before = skipped();

		var response = restTemplate.exchange("/api/feed", HttpMethod.GET, as(bob), String.class);

		assertThat(response.getStatusCode().value()).isEqualTo(200);
		assertThat(response.getBody()).contains("no picture today").doesNotContain("imageUrl").doesNotContain("thumbnailUrl");
		assertThat(skipped() - before).isEqualTo(1);
	}

	@Test
	void whenMediaServiceIsSlowerThanTheDeadlineThePageIsAnsweredWithoutImagesQuickly() {
		AuthResponse alice = register("img5_alice");
		AuthResponse bob = register("img5_bob");
		publishedPostWithImage(alice, "slow");
		follow(bob, alice);
		media.delayMillis = 3_000;
		double before = skipped();

		long started = System.nanoTime();
		List<PostResponse> cards = feed(bob);
		long tookMillis = (System.nanoTime() - started) / 1_000_000;

		assertThat(cards).hasSize(1);
		assertThat(cards.get(0).imageUrl()).isNull();
		assertThat(tookMillis).isLessThan(1_000);
		assertThat(skipped() - before).isEqualTo(1);
	}

	@Test
	void afterEnoughFailuresTheCircuitOpensAndMediaServiceSeesNoMoreCalls() {
		AuthResponse alice = register("img6_alice");
		AuthResponse bob = register("img6_bob");
		publishedPostWithImage(alice, "tripping");
		follow(bob, alice);
		media.failWith = Status.UNAVAILABLE;
		for (int i = 0; i < 10; i++) {
			feed(bob);
		}
		assertThat(mediaUrls.breaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);
		int callsWhenItOpened = media.signedUrlsCalls.get();
		double before = skipped();

		List<PostResponse> cards = feed(bob);

		assertThat(cards).hasSize(1);
		assertThat(cards.get(0).imageUrl()).isNull();
		assertThat(media.signedUrlsCalls.get()).isEqualTo(callsWhenItOpened);
		assertThat(skipped() - before).isEqualTo(1);
	}

	@Test
	void theCallCarriesTheTraceContextToMediaService() {
		AuthResponse alice = register("img7_alice");
		AuthResponse bob = register("img7_bob");
		publishedPostWithImage(alice, "traced");
		follow(bob, alice);

		feed(bob);

		assertThat(media.traceparents).hasSize(1);
		// version-traceid-spanid-flags. The sampled bit is the lowest one: 01, or 03 when the tracer also sets the
		// random-trace-id bit (W3C level 2).
		assertThat(media.traceparents.get(0)).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-0[13]");
	}

	@Test
	void theStartUpWarmUpReachedMediaServiceWithTheDummyKey() throws InterruptedException {
		for (int i = 0; i < 100 && media.warmupCalls.get() == 0; i++) {
			Thread.sleep(50);
		}
		assertThat(media.warmupCalls.get()).isGreaterThanOrEqualTo(1);
	}

	@Test
	void aWarmUpCallIsOutsideTheCircuitBreakerAndTheSkippedCounter() {
		int callsBefore = media.warmupCalls.get();
		double skippedBefore = skipped();

		mediaUrls.warmUp();

		assertThat(media.warmupCalls.get()).isEqualTo(callsBefore + 1);
		assertThat(media.signedUrlsCalls.get()).isZero();
		assertThat(mediaUrls.breaker().getMetrics().getNumberOfBufferedCalls()).isZero();
		assertThat(skipped()).isEqualTo(skippedBefore);
	}

	@Test
	void aFailingWarmUpIsSwallowed() {
		media.failWith = Status.UNAVAILABLE;
		double skippedBefore = skipped();

		mediaUrls.warmUp();

		assertThat(mediaUrls.breaker().getMetrics().getNumberOfBufferedCalls()).isZero();
		assertThat(mediaUrls.breaker().getMetrics().getNumberOfFailedCalls()).isZero();
		assertThat(skipped()).isEqualTo(skippedBefore);
	}

	@Test
	void theWarmUpWaitsForAMediaServiceThatIsNotListeningYet() throws Exception {
		int port;
		try (java.net.ServerSocket socket = new java.net.ServerSocket(0)) {
			port = socket.getLocalPort();
		}
		MediaServiceClient late = new MediaServiceClient(io.micrometer.observation.ObservationRegistry.NOOP,
				new io.micrometer.core.instrument.simple.SimpleMeterRegistry(), "127.0.0.1:" + port,
				java.time.Duration.ofMillis(300), java.time.Duration.ofSeconds(1), java.time.Duration.ofSeconds(5));
		FakeMediaServer lateServer = new FakeMediaServer();
		try {
			Thread warmUp = new Thread(late::warmUp);
			warmUp.start();
			Thread.sleep(1000);
			lateServer.start(port);
			warmUp.join(10_000);

			assertThat(lateServer.warmupCalls.get()).isEqualTo(1);
		}
		finally {
			late.destroy();
			lateServer.stop();
		}
	}

	@Test
	void halfOpenProbesFindAChannelThatReconnectedAtOnce() throws Exception {
		int port;
		try (java.net.ServerSocket socket = new java.net.ServerSocket(0)) {
			port = socket.getLocalPort();
		}
		FakeMediaServer first = new FakeMediaServer();
		first.start(port);
		MediaServiceClient urls = new MediaServiceClient(io.micrometer.observation.ObservationRegistry.NOOP,
				new io.micrometer.core.instrument.simple.SimpleMeterRegistry(), "127.0.0.1:" + port,
				java.time.Duration.ofMillis(300), java.time.Duration.ofSeconds(1), java.time.Duration.ofSeconds(1));
		FakeMediaServer second = new FakeMediaServer();
		try {
			assertThat(urls.signedUrls(List.of("a"))).containsKey("a");
			first.stop();
			// Failing calls make the channel retry and back off; the pauses let it go through several attempts.
			for (int i = 0; i < 6; i++) {
				urls.signedUrls(List.of("a"));
				Thread.sleep(700);
			}
			urls.breaker().transitionToOpenState();
			second.start(port);
			urls.breaker().transitionToHalfOpenState();

			long started = System.nanoTime();
			var result = urls.signedUrls(List.of("b"));

			assertThat(result).containsKey("b");
			assertThat((System.nanoTime() - started) / 1_000_000).isLessThan(500);
		}
		finally {
			urls.destroy();
			first.stop();
			second.stop();
		}
	}

}
