package com.instaklon;

import com.instaklon.user.Role;
import com.instaklon.user.User;
import com.instaklon.user.UserRepository;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.LoginRequest;
import com.instaklon.user.dto.RegisterRequest;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Access tokens are RS256 and carry id, email and role, so a request is authenticated from the token alone
 * (ADR-0010): no user is looked up per request, and a token that is not ours is a 401.
 */
class TokenAuthenticationIntegrationTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	UserRepository userRepository;

	private AuthResponse register(String name) {
		return restTemplate.postForEntity("/api/auth/register", new RegisterRequest(name, name + "@example.com", "password123"),
				AuthResponse.class).getBody();
	}

	private String login(String name) {
		return restTemplate.postForEntity("/api/auth/login", new LoginRequest(name + "@example.com", "password123"),
				AuthResponse.class).getBody().accessToken();
	}

	private int status(String path, String token) {
		HttpHeaders headers = new HttpHeaders();
		if (token != null) {
			headers.setBearerAuth(token);
		}
		return restTemplate.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class).getStatusCode().value();
	}

	private static String part(String token, int index) {
		return new String(Base64.getUrlDecoder().decode(token.split("\\.")[index]), StandardCharsets.UTF_8);
	}

	@Test
	void theIssuedTokenIsRs256WithAKeyIdAndTheUsersClaims() {
		AuthResponse user = register("ta_claims");

		String header = part(user.accessToken(), 0);
		String payload = part(user.accessToken(), 1);

		assertThat(header).contains("\"alg\":\"RS256\"").contains("\"kid\":\"");
		assertThat(payload).contains("\"sub\":\"" + user.userId() + "\"").contains("\"email\":\"ta_claims@example.com\"")
				.contains("\"role\":\"USER\"").contains("\"iss\":\"instaklon\"");
		assertThat(status("/api/users/me", user.accessToken())).isEqualTo(200);
	}

	@Test
	void anOldHs256TokenIsAnswered401() {
		register("ta_old");
		String hs256 = Jwts.builder().subject("ta_old@example.com").issuedAt(new Date())
				.expiration(new Date(System.currentTimeMillis() + 900_000))
				.signWith(Keys.hmacShaKeyFor("dev-only-secret-change-before-any-real-deployment-0123456789".getBytes(StandardCharsets.UTF_8)))
				.compact();

		assertThat(status("/api/users/me", hs256)).isEqualTo(401);
	}

	@Test
	void aTokenWithATamperedRoleIsAnswered401() {
		String token = register("ta_tamper").accessToken();
		String[] parts = token.split("\\.");
		String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(
				part(token, 1).replace("\"role\":\"USER\"", "\"role\":\"ADMIN\"").getBytes(StandardCharsets.UTF_8));

		assertThat(status("/api/admin/moderation/flagged", parts[0] + "." + payload + "." + parts[2])).isEqualTo(401);
	}

	@Test
	void theRoleInTheTokenDecidesNotTheDatabaseRow() {
		register("ta_role");
		String userToken = login("ta_role");
		User row = userRepository.findByEmail("ta_role@example.com").orElseThrow();
		row.setRole(Role.ADMIN);
		userRepository.save(row);

		assertThat(status("/api/admin/moderation/flagged", userToken)).as("the old token still says USER").isEqualTo(403);
		assertThat(status("/api/admin/moderation/flagged", login("ta_role"))).as("the next token says ADMIN: authorized, but the monolith no longer serves the endpoint (ADR-0012)").isEqualTo(404);
	}

	@Test
	void theJwksIsPublicAndHoldsNoPrivateParameters() {
		var response = restTemplate.getForEntity("/.well-known/jwks.json", String.class);

		assertThat(response.getStatusCode().value()).isEqualTo(200);
		assertThat(response.getBody()).contains("\"keys\"").contains("\"kty\":\"RSA\"").contains("\"alg\":\"RS256\"")
				.contains("\"use\":\"sig\"").contains("\"kid\"").contains("\"n\"").contains("\"e\"");
		for (String privateParameter : new String[] { "\"d\"", "\"p\"", "\"q\"", "\"dp\"", "\"dq\"", "\"qi\"" }) {
			assertThat(response.getBody()).doesNotContain(privateParameter);
		}
	}

	@Test
	void theKeyIdOfIssuedTokensIsInTheJwks() {
		String kid = part(register("ta_kid").accessToken(), 0).replaceAll(".*\"kid\":\"([^\"]+)\".*", "$1");

		assertThat(restTemplate.getForObject("/.well-known/jwks.json", String.class)).contains("\"kid\":\"" + kid + "\"");
	}

}
