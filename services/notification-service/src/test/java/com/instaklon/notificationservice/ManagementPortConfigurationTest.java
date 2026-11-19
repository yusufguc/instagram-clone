package com.instaklon.notificationservice;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Reads the shipped application.yml rather than a test override: the integration tests run the management server on
 * a random port of their own, so they would still pass if the shipped configuration put actuator back on the public
 * port.
 */
class ManagementPortConfigurationTest {

	@Test
	void theShippedConfigurationServesActuatorOnItsOwnPortNotOnThePublicOne() throws IOException {
		MutablePropertySources sources = new MutablePropertySources();
		new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"))
				.forEach(sources::addLast);
		PropertySourcesPropertyResolver config = new PropertySourcesPropertyResolver(sources);

		String managementPort = config.getProperty("management.server.port");
		assertThat(managementPort).as("management.server.port").isNotBlank();
		assertThat(managementPort).as("management port differs from the public port")
				.isNotEqualTo(config.getProperty("server.port"));
	}

}
