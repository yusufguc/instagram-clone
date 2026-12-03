package com.instaklon.identity.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Redis only speeds things up here, so a failure is reported and the request carries on. While Redis is down every
 * request fails the same way, so the report is limited to one line per interval instead of one per request.
 */
public final class RedisFailures {

	private static final Logger log = LoggerFactory.getLogger(RedisFailures.class);
	private static final long INTERVAL_MS = 30_000;
	private static final AtomicLong lastReported = new AtomicLong();
	private static final AtomicInteger suppressed = new AtomicInteger();

	private RedisFailures() {
	}

	private static final AtomicLong total = new AtomicLong();

	/** Every failure, logged or not; exposed as a metric. */
	public static long total() {
		return total.get();
	}

	public static void report(String what, RuntimeException failure) {
		total.incrementAndGet();
		long now = System.currentTimeMillis();
		long last = lastReported.get();
		if (now - last >= INTERVAL_MS && lastReported.compareAndSet(last, now)) {
			log.warn("Redis is not working ({}), carrying on without it; {} similar failures were not logged: {}", what,
					suppressed.getAndSet(0), failure.toString());
		}
		else {
			suppressed.incrementAndGet();
		}
	}

}
