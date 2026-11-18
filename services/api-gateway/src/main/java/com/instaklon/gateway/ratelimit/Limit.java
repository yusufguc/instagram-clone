package com.instaklon.gateway.ratelimit;

import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;

/** A token bucket: it refills at replenishRate tokens a second up to burstCapacity, and a request takes one. */
record Limit(String name, int replenishRate, int burstCapacity, RedisRateLimiter limiter) {

	long secondsUntilAToken() {
		return Math.max(1, (long) Math.ceil(1.0 / replenishRate));
	}

}
