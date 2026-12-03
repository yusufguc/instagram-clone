package com.instaklon.common.security;

import com.instaklon.user.Role;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.BadJwtException;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What the core service accepts as an access token (ADR-0017 step 3): the checks the monolith's own parser made, now done
 * by the decoder every other service uses, over a key set. These tokens are signed by JwtService, as the monolith still does.
 */
class AccessTokenVerifierTest {

	private static final long FIFTEEN_MINUTES = 900_000;
	private static final UserPrincipal USER = new UserPrincipal(42L, "a@example.com", Role.USER);

	private static JwtService signer(JwtKeys keys) {
		return new JwtService(keys, FIFTEEN_MINUTES);
	}

	/** Issued ten minutes ago, expired a minute ago (a token whose exp precedes its iat is refused for that, not for expiry). */
	private static String expired(JwtKeys keys) {
		long now = System.currentTimeMillis();
		return Jwts.builder().header().keyId(keys.kid()).and().issuer("instaklon").subject("42").claim("email", "a@example.com")
				.claim("role", "USER").issuedAt(new Date(now - 600_000)).expiration(new Date(now - 60_000))
				.signWith(keys.signingKey(), Jwts.SIG.RS256).compact();
	}

	@Test
	void aTokenSignedByAKeyInTheSetCarriesIdEmailAndRole() {
		JwtKeys keys = JwtKeys.generate("k1");

		TokenClaims claims = TestVerifiers.over(keys).verify(signer(keys).generateToken(USER));

		assertThat(claims).isEqualTo(new TokenClaims(42L, "a@example.com", Role.USER));
	}

	@Test
	void aTokenSignedByAnotherRsaKeyIsRefused() {
		String forged = signer(JwtKeys.generate("k1")).generateToken(USER);

		assertThatThrownBy(() -> TestVerifiers.over(JwtKeys.generate("k1")).verify(forged)).isInstanceOf(BadJwtException.class);
	}

	@Test
	void aTamperedPayloadIsRefusedEvenWithTheOriginalSignature() {
		JwtKeys keys = JwtKeys.generate("k1");
		String[] parts = signer(keys).generateToken(USER).split("\\.");
		String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
		assertThat(payload).contains("\"role\":\"USER\"");
		String tamperedPayload = Base64.getUrlEncoder().withoutPadding()
				.encodeToString(payload.replace("\"role\":\"USER\"", "\"role\":\"ADMIN\"").getBytes(StandardCharsets.UTF_8));

		String tampered = parts[0] + "." + tamperedPayload + "." + parts[2];

		assertThatThrownBy(() -> TestVerifiers.over(keys).verify(tampered)).isInstanceOf(BadJwtException.class);
	}

	@Test
	void anExpiredTokenIsRefused() {
		JwtKeys keys = JwtKeys.generate("k1");
		String token = expired(keys);

		assertThatThrownBy(() -> TestVerifiers.over(keys).verify(token)).isInstanceOf(BadJwtException.class)
				.hasMessageContaining("expired");
	}

	@Test
	void anOldHs256TokenIsRefused() {
		String secret = "the-old-secret-that-is-long-enough-0123456789";
		String hs256 = Jwts.builder().subject("a@example.com").issuedAt(new Date())
				.expiration(new Date(System.currentTimeMillis() + FIFTEEN_MINUTES))
				.signWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8))).compact();

		assertThatThrownBy(() -> TestVerifiers.over(JwtKeys.generate("k1")).verify(hs256)).isInstanceOf(BadJwtException.class);
	}

	@Test
	void aTokenForAnotherIssuerIsRefused() {
		JwtKeys keys = JwtKeys.generate("k1");
		String foreign = Jwts.builder().header().keyId("k1").and().subject("42").issuer("someone-else").claim("email", "a@example.com")
				.claim("role", "USER").expiration(new Date(System.currentTimeMillis() + FIFTEEN_MINUTES))
				.signWith(keys.signingKey(), Jwts.SIG.RS256).compact();

		assertThatThrownBy(() -> TestVerifiers.over(keys).verify(foreign)).isInstanceOf(BadJwtException.class);
	}

	@Test
	void aTokenWithoutTheEmailOrRoleClaimIsRefused() {
		JwtKeys keys = JwtKeys.generate("k1");
		String noEmail = Jwts.builder().header().keyId("k1").and().subject("42").issuer("instaklon").claim("role", "USER")
				.expiration(new Date(System.currentTimeMillis() + FIFTEEN_MINUTES)).signWith(keys.signingKey(), Jwts.SIG.RS256).compact();
		String badRole = Jwts.builder().header().keyId("k1").and().subject("42").issuer("instaklon").claim("email", "a@example.com")
				.claim("role", "SUPERUSER").expiration(new Date(System.currentTimeMillis() + FIFTEEN_MINUTES))
				.signWith(keys.signingKey(), Jwts.SIG.RS256).compact();

		assertThatThrownBy(() -> TestVerifiers.over(keys).verify(noEmail)).isInstanceOf(BadJwtException.class);
		assertThatThrownBy(() -> TestVerifiers.over(keys).verify(badRole)).isInstanceOf(BadJwtException.class);
	}

	@Test
	void duringARotationTokensOfThePreviousKeyAreStillAccepted() {
		JwtKeys oldKeys = JwtKeys.generate(null);
		String oldToken = signer(oldKeys).generateToken(USER);

		JwtKeys rotated = JwtKeys.generate("new", List.of(oldKeys.publicKey()));

		assertThat(TestVerifiers.over(rotated).verify(oldToken).userId()).isEqualTo(42L);
		assertThat(TestVerifiers.over(rotated).verify(signer(rotated).generateToken(USER)).userId()).isEqualTo(42L);
	}

	@Test
	void onceThePreviousKeyIsRemovedItsTokensAreRefused() {
		JwtKeys oldKeys = JwtKeys.generate(null);
		String oldToken = signer(oldKeys).generateToken(USER);

		assertThatThrownBy(() -> TestVerifiers.over(JwtKeys.generate("new")).verify(oldToken)).isInstanceOf(BadJwtException.class);
	}

	@Test
	void anExpiredTokenStaysExpiredUnderThePreviousKeyToo() {
		JwtKeys oldKeys = JwtKeys.generate(null);
		String token = expired(oldKeys);

		assertThatThrownBy(() -> TestVerifiers.over(JwtKeys.generate("new", List.of(oldKeys.publicKey()))).verify(token))
				.isInstanceOf(BadJwtException.class).hasMessageContaining("expired");
	}

}
