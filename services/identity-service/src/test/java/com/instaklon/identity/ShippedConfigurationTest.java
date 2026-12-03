package com.instaklon.identity;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The values that must stay the monolith's for the move to be invisible (ADR-0017), read from the shipped application.yml
 * (placeholders resolved to their defaults; tests override some of them): token lifetimes, the refresh grace, the cookie and the Redis prefix of the sign-in limits.
 */
class ShippedConfigurationTest {

	private static PropertySourcesPropertyResolver shipped() throws IOException {
		MutablePropertySources sources = new MutablePropertySources();
		new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml")).forEach(sources::addLast);
		return new PropertySourcesPropertyResolver(sources);
	}

	@Test
	void lifetimesGraceAndCookieAreTheMonolithsDefaults() throws IOException {
		var config = shipped();

		assertThat(config.getProperty("jwt.access-expiration-ms")).isEqualTo("900000");
		assertThat(config.getProperty("jwt.refresh-expiration-ms")).isEqualTo("604800000");
		assertThat(config.getProperty("jwt.refresh-grace-ms")).isEqualTo("60000");
		assertThat(config.getProperty("jwt.secret")).isEqualTo("dev-only-secret-change-before-any-real-deployment-0123456789");
		assertThat(config.getProperty("jwt.private-key")).as("no key unless configured").isEmpty();
		assertThat(config.getProperty("app.auth.cookie-secure")).isEqualTo("false");
	}

	@Test
	void theSignInLimitsLiveUnderTheirOwnRedisPrefix() throws IOException {
		assertThat(shipped().getProperty("app.ratelimit.key-prefix")).isEqualTo("idn");
	}

}
