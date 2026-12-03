package com.instaklon.identity;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which source addresses may vouch for X-Forwarded-For. Read from the real application.yml, so a loosened pattern
 * (for example one that matches public addresses) fails here. Tomcat matches the whole address against this regex.
 */
class TrustedProxyConfigurationTest {

	private static Pattern trusted() throws IOException {
		var source = new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml")).get(0);
		String pattern = String.valueOf(source.getProperty("server.tomcat.remoteip.internal-proxies"));
		assertThat(pattern).isNotBlank().isNotEqualTo("null");
		return Pattern.compile(resolveDefault(pattern));
	}

	// "${IDENTITY_TRUSTED_PROXIES:<default>}" -> "<default>"
	private static String resolveDefault(String value) {
		return value.startsWith("${") ? value.substring(value.indexOf(':') + 1, value.length() - 1) : value;
	}

	@ParameterizedTest
	@ValueSource(strings = { "127.0.0.1", "127.1.2.3", "0:0:0:0:0:0:0:1", "::1", "10.0.0.5", "172.16.0.1", "172.17.0.2", "172.31.255.254", "192.168.65.1" })
	void loopbackAndTheDockerPrivateRangesAreTrusted(String address) throws IOException {
		assertThat(trusted().matcher(address).matches()).as(address).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "8.8.8.8", "203.0.113.10", "172.15.0.1", "172.32.0.1", "192.169.0.1", "11.0.0.1", "100.64.0.1", "169.254.1.1", "2001:db8::1" })
	void publicAndOtherAddressesAreNot(String address) throws IOException {
		assertThat(trusted().matcher(address).matches()).as(address).isFalse();
	}

	@Test
	void forwardedHeadersAreHandledByTomcatNotByTheFrameworkFilter() throws IOException {
		var source = new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml")).get(0);

		assertThat(source.getProperty("server.forward-headers-strategy")).isEqualTo("native");
	}

}
