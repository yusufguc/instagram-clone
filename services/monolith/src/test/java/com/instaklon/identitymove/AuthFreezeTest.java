package com.instaklon.identitymove;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class AuthFreezeTest {

	@Test
	void startingFrozenFromTheSettingKeepsItFrozenAfterARestart() {
		AuthFreeze freeze = new AuthFreeze(true, Duration.ofSeconds(5));
		assertThat(freeze.isFrozen()).isTrue();
		assertThat(freeze.unfreeze()).isTrue();
		assertThat(freeze.isFrozen()).isFalse();
	}

	@Test
	void itCannotBeUnfrozenWhileAnExportRuns() {
		AuthFreeze freeze = new AuthFreeze(true, Duration.ofSeconds(5));
		assertThat(freeze.beginExport()).isTrue();
		assertThat(freeze.beginExport()).as("a second export").isFalse();
		assertThat(freeze.unfreeze()).isFalse();
		assertThat(freeze.isFrozen()).isTrue();
		freeze.endExport();
		assertThat(freeze.unfreeze()).isTrue();
	}

	@Test
	void retryAfterIsAtLeastOneSecond() {
		assertThat(new AuthFreeze(false, Duration.ZERO).retryAfterSeconds()).isEqualTo(1);
		assertThat(new AuthFreeze(false, Duration.ofSeconds(7)).retryAfterSeconds()).isEqualTo(7);
	}

	@Test
	void shippedConfigurationIsNotFrozenAndExposesTheSwitchesOnlyOnTheManagementPort() throws IOException {
		MutablePropertySources sources = new MutablePropertySources();
		new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml")).forEach(sources::addLast);
		PropertySourcesPropertyResolver config = new PropertySourcesPropertyResolver(sources);

		assertThat(config.getProperty("app.auth.frozen")).isEqualTo("false");
		assertThat(config.getProperty("management.endpoints.web.exposure.include")).contains("authfreeze").contains("identityexport");
		assertThat(config.getProperty("management.server.port")).isNotEqualTo(config.getProperty("server.port"));
	}

}
