package com.instaklon.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Reads the shipped defaults. The benchmark's busiest signed-in user sends about 35 requests a second at the stress
 * peak (1500 iterations/s x ~1.15 requests / 50 users) and about 30 more from the polling pipelines; the limiter must
 * never answer 429 there (ADR-0011 has the arithmetic).
 */
class RateLimitDefaultsTest {

	/** Per second, per user, at the stress peak: 35 from the mixed traffic and up to 30 from the polling pipelines. */
	private static final int BENCH_PEAK_PER_USER = 65;

	private static PropertySourcesPropertyResolver shipped() throws IOException {
		MutablePropertySources sources = new MutablePropertySources();
		new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml")).forEach(sources::addLast);
		return new PropertySourcesPropertyResolver(sources);
	}

	@Test
	void theShippedLimitsAreWellAboveWhatTheBenchmarkSendsPerUserAndPerAddress() throws IOException {
		PropertySourcesPropertyResolver config = shipped();

		assertThat(config.getProperty("gateway.rate-limit.user.replenish-rate", Integer.class)).isGreaterThanOrEqualTo(BENCH_PEAK_PER_USER);
		assertThat(config.getProperty("gateway.rate-limit.user.burst-capacity", Integer.class)).isGreaterThanOrEqualTo(2 * BENCH_PEAK_PER_USER);
		assertThat(config.getProperty("gateway.rate-limit.ip.replenish-rate", Integer.class)).isGreaterThanOrEqualTo(20);
		assertThat(config.getProperty("gateway.rate-limit.ip.burst-capacity", Integer.class)).isGreaterThanOrEqualTo(50);
	}

}
