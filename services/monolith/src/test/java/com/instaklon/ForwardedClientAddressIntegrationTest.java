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
import org.springframework.http.ResponseEntity;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Behind the gateway every request comes from the gateway's address, so the sign-in limits would count all users as
 * one. The monolith therefore takes the client address from X-Forwarded-For, but only when the request comes from a
 * trusted proxy (ADR-0009). These tests connect from loopback, which the configuration trusts.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
		"app.moderation.sweep-interval=PT1H", "app.trending.reconcile-initial-delay=PT1H", "app.trending.reconcile-interval=PT1H",
		"app.ratelimit.key-prefix=rl-fwd-itest", "app.ratelimit.login-failures=1000", "app.ratelimit.login-failures-per-ip=3" })
class ForwardedClientAddressIntegrationTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	StringRedisTemplate redis;

	@BeforeEach
	void forgetEarlierCounts() {
		Set<String> keys = redis.keys("rl-fwd-itest:*");
		if (keys != null && !keys.isEmpty()) {
			redis.delete(keys);
		}
	}

	private int failedLoginFrom(String forwardedFor, String account) {
		HttpHeaders headers = new HttpHeaders();
		headers.set("X-Forwarded-For", forwardedFor);
		ResponseEntity<String> response = restTemplate.postForEntity("/api/auth/login",
				new HttpEntity<>(new LoginRequest(account + "@example.com", "wrong"), headers), String.class);
		return response.getStatusCode().value();
	}

	@Test
	void eachForwardedClientHasItsOwnCountOfFailedSignIns() {
		for (int i = 0; i < 3; i++) {
			assertThat(failedLoginFrom("203.0.113.10", "fwd_a" + i)).isEqualTo(401);
		}

		assertThat(failedLoginFrom("203.0.113.10", "fwd_a_next")).as("the first client is now refused").isEqualTo(429);
		assertThat(failedLoginFrom("203.0.113.20", "fwd_b")).as("a different client behind the same gateway is not").isEqualTo(401);
	}

	@Test
	void theRightmostAddressThatIsNotATrustedProxyIsTheClient() {
		// "forged, real": the gateway appended the address it saw, so the left part is whatever the caller typed
		for (int i = 0; i < 3; i++) {
			assertThat(failedLoginFrom("6.6.6." + i + ", 203.0.113.30", "fwd_c" + i)).isEqualTo(401);
		}

		assertThat(failedLoginFrom("7.7.7.7, 203.0.113.30", "fwd_c_next")).as("changing the forged part is not a fresh start").isEqualTo(429);
		assertThat(failedLoginFrom("6.6.6.0, 203.0.113.31", "fwd_d")).as("another real client with the same forged part is").isEqualTo(401);
	}

}
