package com.instaklon;

import com.instaklon.support.TestAccounts.Account;
import com.instaklon.support.TestIdentity;
import com.instaklon.user.Role;
import com.instaklon.user.dto.UserResponse;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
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
 * (ADR-0010): no user is looked up per request, and a token that is not identity-service's is a 401.
 */
class TokenAuthenticationIntegrationTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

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
	void aTokenWithIdentitysClaimsAuthenticatesAndMeAnswersWithTheTokensEmailAndRole() {
		Account user = accounts.register("ta_claims");

		assertThat(part(user.accessToken(), 0)).contains("\"alg\":\"RS256\"").contains("\"kid\":\"");
		assertThat(part(user.accessToken(), 1)).contains("\"sub\":\"" + user.userId() + "\"").contains("\"iss\":\"instaklon\"");
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(user.accessToken());
		UserResponse me = restTemplate.exchange("/api/users/me", HttpMethod.GET, new HttpEntity<>(headers), UserResponse.class).getBody();
		assertThat(me.id()).isEqualTo(user.userId());
		assertThat(me.username()).isEqualTo("ta_claims");
		assertThat(me.email()).isEqualTo("ta_claims@example.com");
		assertThat(me.role()).isEqualTo(Role.USER);
	}

	@Test
	void anOldHs256TokenIsAnswered401() throws JOSEException {
		accounts.register("ta_old");
		SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), new JWTClaimsSet.Builder().subject("ta_old@example.com")
				.issueTime(new Date()).expirationTime(new Date(System.currentTimeMillis() + 900_000)).build());
		jwt.sign(new MACSigner("dev-only-secret-change-before-any-real-deployment-0123456789".getBytes(StandardCharsets.UTF_8)));

		assertThat(status("/api/users/me", jwt.serialize())).isEqualTo(401);
	}

	@Test
	void aTokenWithATamperedRoleIsAnswered401() {
		String token = accounts.register("ta_tamper").accessToken();
		String[] parts = token.split("\\.");
		String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(
				part(token, 1).replace("\"role\":\"USER\"", "\"role\":\"ADMIN\"").getBytes(StandardCharsets.UTF_8));

		assertThat(status("/api/admin/moderation/flagged", parts[0] + "." + payload + "." + parts[2])).isEqualTo(401);
	}

	@Test
	void theRoleInTheTokenDecidesNotAnyStoredRow() {
		Account user = accounts.register("ta_role");
		String adminToken = accounts.tokenFor(user.userId(), user.email(), Role.ADMIN);

		assertThat(status("/api/admin/moderation/flagged", user.accessToken())).as("a token that says USER").isEqualTo(403);
		assertThat(status("/api/admin/moderation/flagged", adminToken)).as("a token that says ADMIN: authorized, but core-service no longer serves the endpoint (ADR-0012)").isEqualTo(404);
	}

	@Test
	void theApplicationNoLongerPublishesAKeySetOfItsOwn() {
		assertThat(status("/.well-known/jwks.json", null)).as("not an open endpoint any more").isEqualTo(401);
		assertThat(status("/.well-known/jwks.json", TestIdentity.KEY.accessToken(1L, "x@example.com", Role.ADMIN))).as("nor a served one").isEqualTo(404);
	}

}
