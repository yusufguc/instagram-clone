package com.instaklon.gateway.ratelimit;

import io.lettuce.core.ClientOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientConfigurationBuilderCustomizer;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Limits come from the environment (ADR-0011 explains the defaults); see application.yml. */
@Configuration
class RateLimitConfiguration {

	@Bean
	RateLimitFilter rateLimitFilter(
			@Value("${gateway.rate-limit.user.replenish-rate}") int userRate,
			@Value("${gateway.rate-limit.user.burst-capacity}") int userBurst,
			@Value("${gateway.rate-limit.ip.replenish-rate}") int addressRate,
			@Value("${gateway.rate-limit.ip.burst-capacity}") int addressBurst,
			@Value("${gateway.rate-limit.user.requested-tokens:1}") int userRequested,
			@Value("${gateway.rate-limit.ip.requested-tokens:1}") int addressRequested,
			RedisRateLimiterFactory limiters, ClientAddress clientAddress) {
		return new RateLimitFilter(
				new Limit("edge-user", userRate, userBurst, userRequested, limiters.create(userRate, userBurst, userRequested)),
				new Limit("edge-ip", addressRate, addressBurst, addressRequested,
						limiters.create(addressRate, addressBurst, addressRequested)),
				clientAddress);
	}

	/** RedisRateLimiter finds its Redis template and script through the application context it is registered in. */
	@Bean
	RedisRateLimiterFactory redisRateLimiterFactory(org.springframework.context.ApplicationContext context) {
		return (rate, burst, requested) -> {
			RedisRateLimiter limiter = new RedisRateLimiter(rate, burst, requested);
			limiter.setApplicationContext(context);
			return limiter;
		};
	}

	/**
	 * With Redis down, commands fail at once instead of queueing until the command timeout: the limiter then fails open
	 * without making every request wait for it.
	 */
	@Bean
	LettuceClientConfigurationBuilderCustomizer failFastWhenDisconnected() {
		return builder -> builder.clientOptions(ClientOptions.builder()
				.disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
				.autoReconnect(true)
				.build());
	}

	interface RedisRateLimiterFactory {

		RedisRateLimiter create(int replenishRate, int burstCapacity, int requestedTokens);

	}

}
