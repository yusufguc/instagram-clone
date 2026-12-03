package com.instaklon.identity.ratelimit;

import com.instaklon.identity.common.RedisFailures;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * Counters in Redis, one per key, each counting within a window that starts with its first hit. Redis is only a
 * convenience here: when it is down every call lets the request through (and is counted as a Redis failure), because
 * refusing everybody the moment Redis hiccups would be a worse outage than the abuse it guards against.
 */
@Component
public class RateLimiter {

	private final StringRedisTemplate redis;
	private final String prefix;

	public RateLimiter(StringRedisTemplate redis, @Value("${app.ratelimit.key-prefix:ratelimit}") String prefix) {
		this.redis = redis;
		this.prefix = prefix;
	}

	private String key(String name) {
		return prefix + ":" + name;
	}

	/** Counts one more hit and returns how many there are in the window; 0 when Redis is unavailable. */
	public long hit(String name, Duration window) {
		try {
			Long count = redis.opsForValue().increment(key(name));
			if (count == null) {
				return 0;
			}
			// The first hit starts the window; also repair a counter that somehow lost its expiry.
			if (count == 1 || redis.getExpire(key(name)) < 0) {
				redis.expire(key(name), window);
			}
			return count;
		}
		catch (RuntimeException e) {
			RedisFailures.report("counting for the rate limit", e);
			return 0;
		}
	}

	/** The count in the current window without adding to it; 0 when there is none or Redis is unavailable. */
	public long count(String name) {
		try {
			String value = redis.opsForValue().get(key(name));
			return value == null ? 0 : Long.parseLong(value);
		}
		catch (RuntimeException e) {
			RedisFailures.report("reading a rate limit counter", e);
			return 0;
		}
	}

	/** Seconds until the window of this counter ends (at least 1). */
	public long secondsLeft(String name) {
		try {
			Long ttl = redis.getExpire(key(name), TimeUnit.SECONDS);
			return ttl == null || ttl < 1 ? 1 : ttl;
		}
		catch (RuntimeException e) {
			RedisFailures.report("reading a rate limit window", e);
			return 1;
		}
	}

	public void reset(String name) {
		try {
			redis.delete(key(name));
		}
		catch (RuntimeException e) {
			RedisFailures.report("clearing a rate limit counter", e);
		}
	}

}
