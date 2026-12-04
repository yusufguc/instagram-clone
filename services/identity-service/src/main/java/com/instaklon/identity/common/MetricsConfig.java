package com.instaklon.identity.common;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.micrometer.metrics.autoconfigure.MeterRegistryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** core-service's Redis failure counter, under the same name (the outbox gauges live in libs/outbox). */
@Configuration
public class MetricsConfig {

	@Bean
	public MeterRegistryCustomizer<MeterRegistry> redisFailureMetric() {
		return registry -> FunctionCounter.builder("instaklon.redis.failures", RedisFailures.class, c -> RedisFailures.total())
				.description("Redis calls that failed and were skipped").register(registry);
	}

}
