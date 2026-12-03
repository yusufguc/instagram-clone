package com.instaklon.identity;

import com.instaklon.identity.auth.dto.AuthResponse;
import com.instaklon.identity.auth.dto.RegisterRequest;
import com.instaklon.identity.security.JwtKeys;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jwt.SignedJWT;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What the gateway and the other services rely on (ADR-0010, ADR-0017): an access token identity issues, with a key it was
 * given in configuration, is accepted by a consumer that knows only the published key set and checks what they check
 * (RS256, the key id, issuer, expiry, and the claims sub, email and role); and the key set has the monolith's shape.
 */
class TokenCompatibilityIntegrationTest extends IdentityIntegrationTestBase {

	private static final KeyPair CURRENT = rsa();
	private static final KeyPair PREVIOUS = rsa();

	@DynamicPropertySource
	static void configuredKeys(DynamicPropertyRegistry registry) {
		registry.add("jwt.private-key", () -> pem("PRIVATE KEY", CURRENT.getPrivate().getEncoded()));
		registry.add("jwt.key-id", () -> "");
		registry.add("jwt.previous-public-keys", () -> pem("PUBLIC KEY", PREVIOUS.getPublic().getEncoded()));
	}

	@Autowired
	TestRestTemplate restTemplate;

	@LocalServerPort
	int port;

	@Value("${jwt.access-expiration-ms}")
	long accessExpirationMs;

	private static KeyPair rsa() {
		try {
			KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
			generator.initialize(2048);
			return generator.generateKeyPair();
		}
		catch (java.security.GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	private static String pem(String label, byte[] der) {
		return "-----BEGIN " + label + "-----\n" + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(der)
				+ "\n-----END " + label + "-----\n";
	}

	/** A consumer as the gateway and notification-service are built: the key set over HTTP, RS256 only, issuer and expiry checked. */
	private NimbusJwtDecoder consumer() {
		NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri("http://localhost:" + port + "/.well-known/jwks.json")
				.jwsAlgorithm(SignatureAlgorithm.RS256).build();
		decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<Jwt>(
				new JwtTimestampValidator(Duration.ZERO), new JwtIssuerValidator("instaklon")));
		return decoder;
	}

	private AuthResponse register(String username) {
		return restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest(username, username + "@example.com", "password123"), AuthResponse.class).getBody();
	}

	@Test
	void aTokenIdentityIssuesIsAcceptedByAConsumerThatKnowsOnlyTheKeySet() throws Exception {
		AuthResponse user = register("compat1");

		Jwt jwt = consumer().decode(user.accessToken());

		assertThat(jwt.getSubject()).isEqualTo(user.userId().toString());
		assertThat(jwt.getClaimAsString("email")).isEqualTo("compat1@example.com");
		assertThat(jwt.getClaimAsString("role")).isEqualTo("USER");
		assertThat(jwt.getClaimAsString("iss")).isEqualTo("instaklon");
		assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt()).toMillis()).as("the monolith's 15 minutes")
				.isEqualTo(accessExpirationMs).isEqualTo(900_000);
		assertThat(jwt.getClaims().keySet()).as("no claim the monolith does not put").containsExactlyInAnyOrder("sub", "email",
				"role", "iss", "iat", "exp");
		SignedJWT signed = SignedJWT.parse(user.accessToken());
		assertThat(signed.getHeader().getAlgorithm()).isEqualTo(JWSAlgorithm.RS256);
		assertThat(signed.getHeader().getKeyID()).as("the key id is the thumbprint of the configured key")
				.isEqualTo(JwtKeys.thumbprint((RSAPublicKey) CURRENT.getPublic()));
	}

	@Test
	@SuppressWarnings("unchecked")
	void theKeySetHasTheMonolithsShapeAndPublishesTheCurrentAndThePreviousKey() {
		Map<String, Object> jwks = restTemplate.getForObject("/.well-known/jwks.json", Map.class);

		assertThat(jwks.keySet()).containsExactly("keys");
		List<Map<String, Object>> keys = (List<Map<String, Object>>) jwks.get("keys");
		assertThat(keys).hasSize(2);
		assertThat(keys).allSatisfy(jwk -> assertThat(jwk.keySet()).containsExactlyInAnyOrder("kty", "use", "alg", "kid", "n", "e"));
		assertThat(keys.get(0)).containsEntry("kty", "RSA").containsEntry("use", "sig").containsEntry("alg", "RS256")
				.containsEntry("kid", JwtKeys.thumbprint((RSAPublicKey) CURRENT.getPublic())).containsEntry("e", "AQAB");
		assertThat(keys.get(1)).containsEntry("kid", JwtKeys.thumbprint((RSAPublicKey) PREVIOUS.getPublic()));
	}

	@Test
	void aTokenSignedByThePreviousKeyIsAcceptedThroughTheKeySetWhileRotatingAndAForeignOneIsNot() {
		String old = Jwts.builder().header().keyId(JwtKeys.thumbprint((RSAPublicKey) PREVIOUS.getPublic())).and().issuer("instaklon")
				.subject("7").claim("email", "old@example.com").claim("role", "USER")
				.expiration(new Date(System.currentTimeMillis() + 60_000)).signWith(PREVIOUS.getPrivate(), Jwts.SIG.RS256).compact();
		KeyPair stranger = rsa();
		String forged = Jwts.builder().header().keyId(JwtKeys.thumbprint((RSAPublicKey) CURRENT.getPublic())).and().issuer("instaklon")
				.subject("7").claim("email", "old@example.com").claim("role", "ADMIN")
				.expiration(new Date(System.currentTimeMillis() + 60_000)).signWith(stranger.getPrivate(), Jwts.SIG.RS256).compact();

		assertThat(consumer().decode(old).getSubject()).isEqualTo("7");
		assertThatThrownBy(() -> consumer().decode(forged)).isInstanceOf(BadJwtException.class);
	}

	@Test
	void aTokenSignedByTheConfiguredKeyCarriesItsKeyIdInTheHeader() {
		AuthResponse user = register("compat2");

		String header = new String(Base64.getUrlDecoder().decode(user.accessToken().split("\\.")[0]), StandardCharsets.UTF_8);

		assertThat(header).contains("\"alg\":\"RS256\"").contains("\"kid\":\"" + JwtKeys.thumbprint((RSAPublicKey) CURRENT.getPublic()) + "\"");
	}

	@Test
	void theKeySetIsServedAsJsonWithPublicCaching() {
		ResponseEntity<String> response = restTemplate.getForEntity("/.well-known/jwks.json", String.class);

		assertThat(response.getHeaders().getCacheControl()).isEqualTo("max-age=300, public");
	}

}
