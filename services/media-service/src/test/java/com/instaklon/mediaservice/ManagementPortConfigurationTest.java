package com.instaklon.mediaservice;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Reads the shipped application.yml rather than a test override: the integration tests run the servers on ports of
 * their own, so they would still pass if the shipped configuration changed the ports ADR-0014 names.
 */
class ManagementPortConfigurationTest {

	private final PropertySourcesPropertyResolver config = shippedConfiguration();

	private static PropertySourcesPropertyResolver shippedConfiguration() {
		try {
			MutablePropertySources sources = new MutablePropertySources();
			new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"))
					.forEach(sources::addLast);
			return new PropertySourcesPropertyResolver(sources);
		}
		catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	@Test
	void actuatorHasAPortOfItsOwn() {
		assertThat(config.getProperty("management.server.port")).isNotBlank()
				.isNotEqualTo(config.getProperty("server.port"));
	}

	@Test
	void thePortsAreTheOnesTheAdrNames() {
		assertThat(config.getProperty("server.port")).isEqualTo("8085");
		assertThat(config.getProperty("spring.grpc.server.port")).isEqualTo("9085");
		assertThat(config.getProperty("management.server.port")).isEqualTo("8095");
	}

}
