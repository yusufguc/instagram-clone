package com.instaklon.common.security;

import com.instaklon.support.TestSigningKey;
import com.instaklon.user.Role;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.BadJwtException;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What the core service accepts as an access token (ADR-0017): the checks of the decoder every other service uses, over the
 * key set identity-service publishes. The tokens come from a test-only key, with the claims identity issues.
 */
class AccessTokenVerifierTest {

	private static final long FIFTEEN_MINUTES = 900_000;

	@Test
	void aTokenSignedByAKeyInTheSetCarriesIdEmailAndRole() {
		TestSigningKey key = TestSigningKey.generate("k1");

		TokenClaims claims = TestVerifiers.over(key).verify(key.accessToken(42L, "a@example.com", Role.USER));

		assertThat(claims).isEqualTo(new TokenClaims(42L, "a@example.com", Role.USER));
	}

	@Test
	void theRoleComesFromTheToken() {
		TestSigningKey key = TestSigningKey.generate("k1");

		assertThat(TestVerifiers.over(key).verify(key.accessToken(1L, "root@example.com", Role.ADMIN)).role()).isEqualTo(Role.ADMIN);
	}

	@Test
	void aTokenSignedByAnotherRsaKeyIsRefused() {
		String forged = TestSigningKey.generate("k1").accessToken(42L, "a@example.com", Role.USER);

		assertThatThrownBy(() -> TestVerifiers.over(TestSigningKey.generate("k1")).verify(forged)).isInstanceOf(BadJwtException.class);
	}

	@Test
	void aTamperedPayloadIsRefusedEvenWithTheOriginalSignature() {
		TestSigningKey key = TestSigningKey.generate("k1");
		String[] parts = key.accessToken(42L, "a@example.com", Role.USER).split("\\.");
		String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
		assertThat(payload).contains("\"role\":\"USER\"");
		String tamperedPayload = Base64.getUrlEncoder().withoutPadding()
				.encodeToString(payload.replace("\"role\":\"USER\"", "\"role\":\"ADMIN\"").getBytes(StandardCharsets.UTF_8));

		String tampered = parts[0] + "." + tamperedPayload + "." + parts[2];

		assertThatThrownBy(() -> TestVerifiers.over(key).verify(tampered)).isInstanceOf(BadJwtException.class);
	}

	@Test
	void anExpiredTokenIsRefused() {
		TestSigningKey key = TestSigningKey.generate("k1");
		String token = key.expiredToken(42L, "a@example.com", Role.USER);

		assertThatThrownBy(() -> TestVerifiers.over(key).verify(token)).isInstanceOf(BadJwtException.class)
				.hasMessageContaining("expired");
	}

	@Test
	void anOldHs256TokenIsRefused() throws JOSEException {
		byte[] secret = "the-old-secret-that-is-long-enough-0123456789".getBytes(StandardCharsets.UTF_8);
		SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), new JWTClaimsSet.Builder().subject("a@example.com")
				.issueTime(new Date()).expirationTime(new Date(System.currentTimeMillis() + FIFTEEN_MINUTES)).build());
		jwt.sign(new MACSigner(secret));
		String hs256 = jwt.serialize();

		assertThatThrownBy(() -> TestVerifiers.over(TestSigningKey.generate("k1")).verify(hs256)).isInstanceOf(BadJwtException.class);
	}

	@Test
	void aTokenForAnotherIssuerIsRefused() {
		TestSigningKey key = TestSigningKey.generate("k1");
		String foreign = key.sign(new JWTClaimsSet.Builder().subject("42").issuer("someone-else").claim("email", "a@example.com")
				.claim("role", "USER").expirationTime(new Date(System.currentTimeMillis() + FIFTEEN_MINUTES)).build());

		assertThatThrownBy(() -> TestVerifiers.over(key).verify(foreign)).isInstanceOf(BadJwtException.class);
	}

	@Test
	void aTokenWithoutTheEmailOrWithAnUnknownRoleIsRefused() {
		TestSigningKey key = TestSigningKey.generate("k1");
		Date exp = new Date(System.currentTimeMillis() + FIFTEEN_MINUTES);
		String noEmail = key.sign(new JWTClaimsSet.Builder().subject("42").issuer("instaklon").claim("role", "USER").expirationTime(exp).build());
		String badRole = key.sign(new JWTClaimsSet.Builder().subject("42").issuer("instaklon").claim("email", "a@example.com")
				.claim("role", "SUPERUSER").expirationTime(exp).build());

		assertThatThrownBy(() -> TestVerifiers.over(key).verify(noEmail)).isInstanceOf(BadJwtException.class);
		assertThatThrownBy(() -> TestVerifiers.over(key).verify(badRole)).isInstanceOf(BadJwtException.class);
	}

	@Test
	void duringARotationTokensOfBothPublishedKeysAreAccepted() {
		TestSigningKey oldKey = TestSigningKey.generate(null);
		TestSigningKey newKey = TestSigningKey.generate("new");
		AccessTokenVerifier verifier = TestVerifiers.over(newKey, oldKey);

		assertThat(verifier.verify(oldKey.accessToken(42L, "a@example.com", Role.USER)).userId()).isEqualTo(42L);
		assertThat(verifier.verify(newKey.accessToken(42L, "a@example.com", Role.USER)).userId()).isEqualTo(42L);
	}

	@Test
	void onceAKeyIsNoLongerPublishedItsTokensAreRefused() {
		TestSigningKey oldKey = TestSigningKey.generate(null);
		String oldToken = oldKey.accessToken(42L, "a@example.com", Role.USER);

		assertThatThrownBy(() -> TestVerifiers.over(TestSigningKey.generate("new")).verify(oldToken)).isInstanceOf(BadJwtException.class);
	}

}
