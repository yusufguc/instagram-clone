package com.instaklon;

import com.instaklon.user.dto.LoginRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The other half of the trust rule: when the request does not come from a trusted proxy, X-Forwarded-For is just a
 * string the caller typed and must change nothing. The test cannot connect from a public address, so it narrows the
 * trusted list to an address that is not loopback: the test client (loopback) is then an untrusted source.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
		"app.moderation.sweep-interval=PT1H", "app.trending.reconcile-initial-delay=PT1H", "app.trending.reconcile-interval=PT1H",
		"app.ratelimit.key-prefix=rl-untrusted-itest", "app.ratelimit.login-failures=1000", "app.ratelimit.login-failures-per-ip=3",
		"server.tomcat.remoteip.internal-proxies=192\\.0\\.2\\.1" })
class ForwardedHeadersFromUntrustedSourceIntegrationTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	StringRedisTemplate redis;

	@BeforeEach
	void forgetEarlierCounts() {
		Set<String> keys = redis.keys("rl-untrusted-itest:*");
		if (keys != null && !keys.isEmpty()) {
			redis.delete(keys);
		}
	}

	private int failedLoginFrom(String forwardedFor, String account) {
		HttpHeaders headers = new HttpHeaders();
		headers.set("X-Forwarded-For", forwardedFor);
		return restTemplate.postForEntity("/api/auth/login",
				new HttpEntity<>(new LoginRequest(account + "@example.com", "wrong"), headers), String.class).getStatusCode().value();
	}

	@Test
	void aForgedForwardedForFromAnUntrustedSourceDoesNotChangeWhoIsCounted() {
		for (int i = 0; i < 3; i++) {
			assertThat(failedLoginFrom("203.0.113." + i, "untrusted_a" + i)).isEqualTo(401);
		}

		assertThat(failedLoginFrom("198.51.100.1", "untrusted_b")).as("a new forged address is not a fresh start").isEqualTo(429);
	}

}
