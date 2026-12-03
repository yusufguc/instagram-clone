package com.instaklon.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Duration;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** Redis is only a convenience at the edge: when it is gone the limiter lets requests through (as the monolith's does). */
class RedisOutageTest extends GatewayTestBase {

	@DynamicPropertySource
	static void noRedis(DynamicPropertyRegistry registry) {
		sharedJwks(registry);
		// Nothing listens on port 1.
		registry.add("spring.data.redis.host", () -> "127.0.0.1");
		registry.add("spring.data.redis.port", () -> "1");
		registry.add("gateway.rate-limit.user.burst-capacity", () -> "1");
		registry.add("gateway.rate-limit.user.replenish-rate", () -> "1");
		registry.add("gateway.rate-limit.ip.burst-capacity", () -> "1");
		registry.add("gateway.rate-limit.ip.replenish-rate", () -> "1");
	}

	@Test
	void everyRequestPassesAndNoneWaitsForRedisToTimeOut() {
		String token = bearer(Tokens.valid(KEY, "5"));
		long started = System.nanoTime();

		IntStream.range(0, 20).forEach(i -> {
			client.get().uri("/api/feed").header(HttpHeaders.AUTHORIZATION, token).exchange().expectStatus().isOk();
			client.post().uri("/api/auth/login").exchange().expectStatus().isOk();
		});

		assertThat(UPSTREAM.seen()).hasSize(20);
		assertThat(IDENTITY.seen()).hasSize(20);
		assertThat(Duration.ofNanos(System.nanoTime() - started)).as("40 requests with Redis down").isLessThan(Duration.ofSeconds(10));
	}

}
