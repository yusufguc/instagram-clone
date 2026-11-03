package com.instaklon;

import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The user cache lives in Redis, which is not as protected as the database, and everything in it can be read by
 * whoever can reach Redis. What the request filter needs from a user is who they are and what they may do, never
 * the password hash, so that must not be in there.
 */
class UserCacheContentIntegrationTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	StringRedisTemplate redis;

	private List<String> cachedUserEntries(String email) {
		List<String> values = new ArrayList<>();
		try (Cursor<String> keys = redis.scan(ScanOptions.scanOptions().match("*ByEmail::" + email).count(1000).build())) {
			keys.forEachRemaining(key -> values.add(key + " = " + redis.opsForValue().get(key)));
		}
		return values;
	}

	@Test
	void whatIsCachedAboutAUserHoldsNoPasswordHash() {
		AuthResponse user = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("uc_user", "uc_user@example.com", "password123"), AuthResponse.class).getBody();
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(user.accessToken());
		restTemplate.exchange("/api/users/me", HttpMethod.GET, new HttpEntity<>(headers), String.class);

		List<String> entries = cachedUserEntries("uc_user@example.com");

		assertThat(entries).as("an authenticated request caches the user").isNotEmpty();
		assertThat(entries).allSatisfy(entry -> assertThat(entry)
				.doesNotContainIgnoringCase("password").doesNotContain("$2a$").doesNotContain("$2b$"));
	}

	@Test
	void signingInAndUsingTheTokenStillWorkAndTheRoleIsKnown() {
		restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("uc_login", "uc_login@example.com", "password123"), AuthResponse.class);

		AuthResponse login = restTemplate.postForEntity("/api/auth/login",
				new com.instaklon.user.dto.LoginRequest("uc_login@example.com", "password123"), AuthResponse.class).getBody();
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(login.accessToken());

		assertThat(restTemplate.exchange("/api/users/me", HttpMethod.GET, new HttpEntity<>(headers), String.class)
				.getStatusCode().value()).isEqualTo(200);
		assertThat(restTemplate.exchange("/api/admin/moderation/flagged", HttpMethod.GET, new HttpEntity<>(headers),
				String.class).getStatusCode().value()).as("a plain user is not an admin").isEqualTo(403);
		assertThat(restTemplate.postForEntity("/api/auth/login",
				new com.instaklon.user.dto.LoginRequest("uc_login@example.com", "wrong-password"), String.class)
				.getStatusCode().value()).as("a wrong password is still refused").isEqualTo(401);
	}

}
