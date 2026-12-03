package com.instaklon.gateway.ratelimit;

import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;

/**
 * A token bucket: it refills at replenishRate tokens a second up to burstCapacity, and a request takes requestedTokens
 * (1 unless configured otherwise).
 */
record Limit(String name, int replenishRate, int burstCapacity, int requestedTokens, RedisRateLimiter limiter) {

	long secondsUntilAToken() {
		return Math.max(1, (long) Math.ceil((double) requestedTokens / replenishRate));
	}

}
