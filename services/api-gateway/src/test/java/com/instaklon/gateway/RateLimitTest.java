package com.instaklon.gateway;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/** The request limiter, with limits small enough to hit: users 3 requests in a burst and 1 per second after that. */
class RateLimitTest extends GatewayTestBase {

	@DynamicPropertySource
	static void lowLimits(DynamicPropertyRegistry registry) {
		sharedJwks(registry);
		sharedRedis(registry);
		registry.add("gateway.rate-limit.user.replenish-rate", () -> "1");
		registry.add("gateway.rate-limit.user.burst-capacity", () -> "3");
		// The address bucket must stay empty once drained for as long as a test runs. With one token a request and a refill of
		// one token a second, a slow runner (class loading, a busy CI machine) let a token come back between two requests
		// and a request that should get 429 got 200. A request now takes 30 tokens of a bucket of 60 that refills 1 a
		// second: two requests get through, and the next one is 30 seconds away however slow the machine is.
		registry.add("gateway.rate-limit.ip.replenish-rate", () -> "1");
		registry.add("gateway.rate-limit.ip.burst-capacity", () -> "60");
		registry.add("gateway.rate-limit.ip.requested-tokens", () -> "30");
	}

	@Autowired
	ReactiveStringRedisTemplate redis;

	@BeforeEach
	void emptyBuckets() {
		// The first requests of a run are slow (class loading, connections): a bucket that refills once a second would
		// refill during them and the test would count tokens that were not meant to be there.
		get("/api/feed", someone()).expectStatus().isOk();
		redis.execute(connection -> connection.serverCommands().flushAll()).blockLast();
		UPSTREAM.forget();
	}

	private WebTestClient.ResponseSpec get(String path, String token) {
		WebTestClient.RequestHeadersSpec<?> request = client.get().uri(path);
		if (token != null) {
			request = request.header(HttpHeaders.AUTHORIZATION, bearer(token));
		}
		return request.exchange();
	}

	/**
	 * Sends until the first 429 and returns how many got through. A bucket refills while a test runs, so a test cannot
	 * count requests to the exact one; it drains the bucket and then checks what a drained bucket does.
	 */
	private int drain(Supplier<WebTestClient.ResponseSpec> request) {
		for (int allowed = 0; allowed < 20; allowed++) {
			if (request.get().returnResult(Void.class).getStatus().value() == 429) {
				return allowed;
			}
		}
		throw new AssertionError("20 requests and no 429");
	}

	private static String someone() {
		return Tokens.valid(KEY, String.valueOf(Math.abs(UUID.randomUUID().getMostSignificantBits())));
	}

	@Test
	void aUserOverTheirBurstGets429WithRetryAfterAndTheRequestIsNotForwarded() {
		String token = someone();
		int allowed = drain(() -> get("/api/feed", token));

		assertThat(allowed).as("at least the burst got through").isGreaterThanOrEqualTo(3);
		get("/api/feed", token).expectStatus().isEqualTo(429)
				.expectHeader().valueEquals(HttpHeaders.RETRY_AFTER, "1")
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
				.expectBody().jsonPath("$.error").isNotEmpty();
		assertThat(UPSTREAM.seen()).as("only what was allowed reached the monolith").hasSize(allowed);
	}

	@Test
	void aRefusedRequestIsReadableByTheBrowser() {
		String token = someone();
		drain(() -> get("/api/feed", token));

		client.get().uri("/api/feed").header(HttpHeaders.AUTHORIZATION, bearer(token)).header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN)
				.exchange().expectStatus().isEqualTo(429)
				.expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONTEND_ORIGIN);
	}

	@Test
	void theBucketRefillsAndTheUserIsLetThroughAgain() throws InterruptedException {
		String token = someone();
		drain(() -> get("/api/feed", token));

		Thread.sleep(1_200);

		get("/api/feed", token).expectStatus().isOk();
	}

	@Test
	void usersDoNotShareABucket() {
		String busy = someone();
		String quiet = someone();
		drain(() -> get("/api/feed", busy));

		get("/api/feed", busy).expectStatus().isEqualTo(429);
		get("/api/feed", quiet).expectStatus().isOk();
	}

	@Test
	void theSameUserOnAnotherDeviceSharesTheirBucketBecauseTheKeyIsTheUserNotTheAddress() {
		String first = Tokens.valid(KEY, "777001");
		String second = Tokens.valid(KEY, "777001"); // another login of the same user
		drain(() -> get("/api/feed", first));

		get("/api/feed", second).expectStatus().isEqualTo(429);
	}

	@Test
	void withoutAUserTheAddressTheGatewaySawIsTheKeyAndAForgedForwardedForChangesNothing() {
		int[] attempt = {0};
		int allowed = drain(() -> client.post().uri("/api/auth/login").header("X-Forwarded-For", "1.1.1." + attempt[0]++).exchange());

		assertThat(allowed).as("a new forwarded address each time did not earn a new bucket").isEqualTo(2);
		client.post().uri("/api/auth/login").header("X-Forwarded-For", "2.2.2.2").exchange()
				.expectStatus().isEqualTo(429).expectHeader().exists(HttpHeaders.RETRY_AFTER);
		client.post().uri("/api/auth/register").header("X-Forwarded-For", "3.3.3.3").exchange().expectStatus().isEqualTo(429);
		assertThat(IDENTITY.seen()).as("only what was allowed reached identity-service").hasSize(allowed);
		assertThat(UPSTREAM.seen()).isEmpty();
	}

	@Test
	void aTokenOnAPublicPathIsNotTrustedSoItDoesNotGetThePerUserBucket() {
		String token = someone();

		int allowed = drain(() -> client.post().uri("/api/auth/refresh").header(HttpHeaders.AUTHORIZATION, bearer(token)).exchange());

		assertThat(allowed).as("2 = the address bucket; 3 would have been the user's").isEqualTo(2);
	}

	@Test
	void signedInUsersAreNotCountedAgainstTheAddressBucket() {
		drain(() -> client.post().uri("/api/auth/login").exchange());

		client.post().uri("/api/auth/login").exchange().expectStatus().isEqualTo(429);
		get("/api/feed", someone()).expectStatus().isOk();
	}

	@Test
	void unroutedPathsAreNotCounted() {
		for (int i = 0; i < 6; i++) {
			client.get().uri("/nothing-here").exchange().expectStatus().isNotFound();
		}

		client.post().uri("/api/auth/login").exchange().expectStatus().isOk();
	}

}
