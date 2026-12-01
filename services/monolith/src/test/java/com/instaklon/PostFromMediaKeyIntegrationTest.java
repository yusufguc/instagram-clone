package com.instaklon;

import com.instaklon.media.MediaServiceClient;
import com.instaklon.post.PostRepository;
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
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Step 5 of ADR-0014: a post is created from a media key. The real gRPC client against the fake media-service: what
 * matters is that nothing is saved on a key nobody could confirm, that "not yours" and "no such key" look the same, and
 * that an outage of media-service is a 503 that does not hang.
 */
class PostFromMediaKeyIntegrationTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	PostRepository posts;

	@Autowired
	MediaServiceClient mediaClient;

	@Autowired
	MeterRegistry metrics;

	@Autowired
	JdbcTemplate jdbc;

	@BeforeEach
	void startFromAHealthyMediaService() {
		media.reset();
		mediaClient.ownerBreaker().reset();
	}

	@AfterEach
	void leaveAHealthyMediaService() {
		media.reset();
		mediaClient.ownerBreaker().reset();
	}

	private double unavailable() {
		return metrics.counter("instaklon.posts.create_unavailable", "reason", "media_unavailable").count();
	}

	private AuthResponse register(String username) {
		return restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest(username, username + "@example.com", "password123"), AuthResponse.class).getBody();
	}

	private static String newKey() {
		return "posts/" + UUID.randomUUID() + ".png";
	}

	private <T> ResponseEntity<T> create(AuthResponse who, String mediaKey, String caption, Class<T> type) {
		HttpHeaders headers = new HttpHeaders();
		if (who != null) {
			headers.setBearerAuth(who.accessToken());
		}
		Map<String, String> body = new java.util.HashMap<>();
		body.put("mediaKey", mediaKey);
		body.put("caption", caption);
		return restTemplate.exchange("/api/posts", HttpMethod.POST, new HttpEntity<>(body, headers), type);
	}

	private long postsOf(AuthResponse who) {
		return jdbc.queryForObject("SELECT count(*) FROM posts WHERE user_id = ?", Long.class, who.userId());
	}

	@Test
	void anOwnedKeyBecomesAPendingPostWithTheKeysAndTheEventCarriesThem() {
		AuthResponse alice = register("mk1_alice");
		String key = newKey();
		media.thumbnailKey = "posts/thumbnails/" + UUID.randomUUID() + ".jpg";

		ResponseEntity<PostResponse> response = create(alice, key, "from a key", PostResponse.class);

		assertThat(response.getStatusCode().value()).isEqualTo(201);
		PostResponse card = response.getBody();
		assertThat(card.caption()).isEqualTo("from a key");
		assertThat(card.status().name()).isEqualTo("PENDING");
		assertThat(card.imageUrl()).isEqualTo(FakeMediaServer.urlFor(key));
		assertThat(card.thumbnailUrl()).isEqualTo(FakeMediaServer.urlFor(media.thumbnailKey));
		assertThat(posts.findById(card.id()).orElseThrow()).satisfies(post -> {
			assertThat(post.getMediaKey()).isEqualTo(key);
			assertThat(post.getThumbnailKey()).isEqualTo(media.thumbnailKey);
		});
		assertThat(media.checkedOwners).containsExactly(key + "|" + alice.userId());
		List<String> events = jdbc.queryForList("SELECT payload FROM outbox_events WHERE topic = 'post-uploaded' AND event_key = ?",
				String.class, card.id().toString());
		assertThat(events).singleElement().asString().contains(key).contains(media.thumbnailKey)
				.contains("\"postId\":" + card.id()).contains("\"authorId\":" + alice.userId());
	}

	@Test
	void aKeyWithoutAThumbnailGivesAPostWithoutOne() {
		AuthResponse alice = register("mk1b_alice");
		media.thumbnailKey = "";

		PostResponse card = create(alice, newKey(), "no thumb", PostResponse.class).getBody();

		assertThat(posts.findById(card.id()).orElseThrow().getThumbnailKey()).isNull();
	}

	@Test
	void aKeyThatIsNotTheCallersIsABadRequestWithOneGenericMessageAndNothingIsSaved() {
		AuthResponse alice = register("mk2_alice");
		media.owned = false;

		ResponseEntity<Map> response = create(alice, newKey(), "not mine", Map.class);

		assertThat(response.getStatusCode().value()).isEqualTo(400);
		assertThat(response.getBody()).containsOnlyKeys("error");
		assertThat(response.getBody().get("error")).isEqualTo("mediaKey is not valid");
		assertThat(postsOf(alice)).isZero();
		assertThat(media.checkOwnerCalls.get()).isEqualTo(1);
	}

	@Test
	void notOwnedAndUnknownLookTheSameAndAreNotFailuresForTheCircuit() {
		AuthResponse alice = register("mk2b_alice");
		media.owned = false;

		// media-service answers owned=false for both; 12 answers in a row must not open the circuit
		for (int i = 0; i < 12; i++) {
			assertThat(create(alice, newKey(), "x", Map.class).getStatusCode().value()).isEqualTo(400);
		}

		assertThat(mediaClient.ownerBreaker().getState()).isEqualTo(CircuitBreaker.State.CLOSED);
		assertThat(media.checkOwnerCalls.get()).isEqualTo(12);
	}

	@Test
	void whenMediaServiceIsUnavailableTheAnswerIs503TheCounterGoesUpAndNothingIsSaved() {
		AuthResponse alice = register("mk3_alice");
		media.failWith = Status.UNAVAILABLE;
		double before = unavailable();

		ResponseEntity<Map> response = create(alice, newKey(), "no media", Map.class);

		assertThat(response.getStatusCode().value()).isEqualTo(503);
		assertThat(response.getBody().get("error")).isEqualTo("photo service is unavailable, try again");
		assertThat(unavailable() - before).isEqualTo(1);
		assertThat(postsOf(alice)).isZero();
	}

	@Test
	void whenMediaServiceIsSlowerThanTheDeadlineTheAnswerIs503WellWithinTwoSeconds() {
		AuthResponse alice = register("mk4_alice");
		media.delayMillis = 3_000;
		double before = unavailable();

		long started = System.nanoTime();
		ResponseEntity<Map> response = create(alice, newKey(), "slow", Map.class);
		long tookMillis = (System.nanoTime() - started) / 1_000_000;

		assertThat(response.getStatusCode().value()).isEqualTo(503);
		assertThat(tookMillis).isGreaterThanOrEqualTo(900).isLessThan(1_800);
		assertThat(unavailable() - before).isEqualTo(1);
		assertThat(postsOf(alice)).isZero();
	}

	@Test
	void afterEnoughFailuresTheCircuitOpensAndMediaServiceSeesNoMoreCheckOwnerCalls() {
		AuthResponse alice = register("mk5_alice");
		media.failWith = Status.UNAVAILABLE;
		for (int i = 0; i < 10; i++) {
			create(alice, newKey(), "tripping", Map.class);
		}
		assertThat(mediaClient.ownerBreaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);
		int callsWhenItOpened = media.checkOwnerCalls.get();
		double before = unavailable();

		ResponseEntity<Map> response = create(alice, newKey(), "after open", Map.class);

		assertThat(response.getStatusCode().value()).isEqualTo(503);
		assertThat(media.checkOwnerCalls.get()).isEqualTo(callsWhenItOpened);
		assertThat(unavailable() - before).isEqualTo(1);
		// the feed's own circuit is separate: it is still closed
		assertThat(mediaClient.breaker().getState()).isEqualTo(CircuitBreaker.State.CLOSED);
	}

	@Test
	void aKeyThatAlreadyHasAPostIs409ForItsOwner() {
		AuthResponse alice = register("mk6_alice");
		String key = newKey();
		assertThat(create(alice, key, "first", PostResponse.class).getStatusCode().value()).isEqualTo(201);

		ResponseEntity<Map> second = create(alice, key, "second", Map.class);

		assertThat(second.getStatusCode().value()).isEqualTo(409);
		assertThat(second.getBody().get("error")).isEqualTo("this photo already has a post");
		assertThat(postsOf(alice)).isEqualTo(1);
		// the failed second attempt left no event behind: the whole transaction rolled back
		assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE topic = 'post-uploaded' AND payload LIKE ?", Long.class,
				"%" + key + "%")).isEqualTo(1);
	}

	@Test
	void theCallCarriesTheTraceContextToMediaService() {
		AuthResponse alice = register("mk7_alice");

		create(alice, newKey(), "traced", PostResponse.class);

		assertThat(media.checkOwnerTraceparents).hasSize(1);
		assertThat(media.checkOwnerTraceparents.get(0)).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-0[13]");
	}

	@Test
	void aBadCaptionOrAMissingKeyIsRefusedWithoutAskingMediaService() {
		AuthResponse alice = register("mk8_alice");

		assertThat(create(alice, newKey(), "  ", Map.class).getStatusCode().value()).isEqualTo(400);
		assertThat(create(alice, newKey(), "x".repeat(2201), Map.class).getStatusCode().value()).isEqualTo(400);
		assertThat(create(alice, null, "no key", Map.class).getStatusCode().value()).isEqualTo(400);
		assertThat(create(alice, " ", "blank key", Map.class).getStatusCode().value()).isEqualTo(400);

		assertThat(media.checkOwnerCalls.get()).isZero();
	}

	@Test
	void creatingAPostNeedsAToken() {
		assertThat(create(null, newKey(), "anon", Map.class).getStatusCode().value()).isEqualTo(401);

		assertThat(media.checkOwnerCalls.get()).isZero();
	}

	@Test
	void theStartUpWarmUpAlsoReachedCheckOwner() throws InterruptedException {
		for (int i = 0; i < 100 && media.checkOwnerWarmupCalls.get() == 0; i++) {
			Thread.sleep(50);
		}
		assertThat(media.checkOwnerWarmupCalls.get()).isGreaterThanOrEqualTo(1);
	}

}
