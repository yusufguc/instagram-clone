package com.instaklon.common;

import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.micrometer.metrics.autoconfigure.MeterRegistryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.time.Instant;

/**
 * The numbers that show this system's own trouble spots, read from the database when metrics are scraped:
 * posts waiting for moderation (the outbox gauges live in libs/outbox). A growing count or age means something
 * downstream (Kafka, the model service, a consumer) is not keeping up.
 */
@Configuration
public class MetricsConfig {

	// The repositories are looked up only when a gauge is read: the meter registry is created very early (Redis and
	// the database report to it), so asking for them here would make the registry wait on what waits on the registry.
	@Bean
	public MeterRegistryCustomizer<MeterRegistry> businessMetrics(ObjectProvider<PostRepository> posts) {
		return registry -> {
			Gauge.builder("instaklon.posts.pending.moderation", () -> posts.getObject().countByStatus(PostStatus.PENDING))
					.description("Posts still waiting for a moderation verdict")
					.register(registry);
			Gauge.builder("instaklon.posts.oldest.pending.age", () -> ageSeconds(posts.getObject().oldestCreatedAt(PostStatus.PENDING)))
					.baseUnit("seconds").description("How long the oldest pending post has been waiting")
					.register(registry);
			FunctionCounter.builder("instaklon.redis.failures", RedisFailures.class, c -> RedisFailures.total())
					.description("Redis calls that failed and were skipped").register(registry);
		};
	}

	private static double ageSeconds(Instant since) {
		return since == null ? 0 : Duration.between(since, Instant.now()).toMillis() / 1000.0;
	}

}
