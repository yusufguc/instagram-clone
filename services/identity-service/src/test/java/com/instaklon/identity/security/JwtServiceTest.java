package com.instaklon.identity.security;

import com.instaklon.identity.user.Role;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

	private static final long FIFTEEN_MINUTES = 900_000;
	private static final UserPrincipal USER = new UserPrincipal(42L, "a@example.com", Role.USER);

	private static JwtService service(JwtKeys keys) {
		return new JwtService(keys, FIFTEEN_MINUTES);
	}

	@Test
	void aTokenSignedByOurKeyValidatesAndCarriesIdEmailAndRole() {
		JwtService jwt = service(JwtKeys.generate("k1"));

		TokenClaims claims = jwt.verify(jwt.generateToken(USER));

		assertThat(claims.userId()).isEqualTo(42L);
		assertThat(claims.email()).isEqualTo("a@example.com");
		assertThat(claims.role()).isEqualTo(Role.USER);
	}

	@Test
	void theHeaderNamesTheAlgorithmAndTheKey() {
		String token = service(JwtKeys.generate("k1")).generateToken(USER);

		String header = new String(Base64.getUrlDecoder().decode(token.split("\\.")[0]), StandardCharsets.UTF_8);

		assertThat(header).contains("\"alg\":\"RS256\"").contains("\"kid\":\"k1\"");
	}

	@Test
	void theClaimsAreIdAsSubjectEmailRoleAndIssuer() {
		String token = service(JwtKeys.generate("k1")).generateToken(new UserPrincipal(7L, "b@example.com", Role.ADMIN));

		String payload = new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8);

		assertThat(payload).contains("\"sub\":\"7\"").contains("\"email\":\"b@example.com\"").contains("\"role\":\"ADMIN\"")
				.contains("\"iss\":\"instaklon\"").contains("\"iat\":").contains("\"exp\":");
	}

	@Test
	void aTokenSignedByAnotherRsaKeyIsRefused() {
		String forged = service(JwtKeys.generate("k1")).generateToken(USER);

		assertThatThrownBy(() -> service(JwtKeys.generate("k1")).verify(forged)).isInstanceOf(JwtException.class);
	}

	@Test
	void aTamperedPayloadIsRefusedEvenWithTheOriginalSignature() {
		JwtService jwt = service(JwtKeys.generate("k1"));
		String[] parts = jwt.generateToken(USER).split("\\.");
		String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
		assertThat(payload).contains("\"role\":\"USER\"");
		String tamperedPayload = Base64.getUrlEncoder().withoutPadding()
				.encodeToString(payload.replace("\"role\":\"USER\"", "\"role\":\"ADMIN\"").getBytes(StandardCharsets.UTF_8));

		String tampered = parts[0] + "." + tamperedPayload + "." + parts[2];

		assertThatThrownBy(() -> jwt.verify(tampered)).isInstanceOf(JwtException.class);
	}

	@Test
	void anExpiredTokenIsRefused() {
		JwtKeys keys = JwtKeys.generate("k1");
		String token = new JwtService(keys, -1_000).generateToken(USER);

		assertThatThrownBy(() -> service(keys).verify(token)).isInstanceOf(ExpiredJwtException.class);
	}

	@Test
	void anOldHs256TokenIsRefused() {
		String secret = "the-old-secret-that-is-long-enough-0123456789";
		String hs256 = Jwts.builder().subject("a@example.com").issuedAt(new Date())
				.expiration(new Date(System.currentTimeMillis() + FIFTEEN_MINUTES))
				.signWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8))).compact();

		assertThatThrownBy(() -> service(JwtKeys.generate("k1")).verify(hs256)).isInstanceOf(JwtException.class);
	}

	@Test
	void aTokenForAnotherIssuerIsRefused() {
		JwtKeys keys = JwtKeys.generate("k1");
		String foreign = Jwts.builder().subject("42").issuer("someone-else").claim("email", "a@example.com")
				.claim("role", "USER").expiration(new Date(System.currentTimeMillis() + FIFTEEN_MINUTES))
				.signWith(keys.signingKey(), Jwts.SIG.RS256).compact();

		assertThatThrownBy(() -> service(keys).verify(foreign)).isInstanceOf(JwtException.class);
	}

	@Test
	void duringARotationTokensOfThePreviousKeyAreStillAccepted() {
		JwtKeys oldKeys = JwtKeys.generate("old");
		String oldToken = service(oldKeys).generateToken(USER);

		JwtKeys rotated = JwtKeys.generate("new", List.of(oldKeys.publicKey()));

		assertThat(service(rotated).verify(oldToken).userId()).isEqualTo(42L);
		assertThat(service(rotated).verify(service(rotated).generateToken(USER)).userId()).isEqualTo(42L);
	}

	@Test
	void onceThePreviousKeyIsRemovedItsTokensAreRefused() {
		JwtKeys oldKeys = JwtKeys.generate("old");
		String oldToken = service(oldKeys).generateToken(USER);

		JwtKeys afterRemoval = JwtKeys.generate("new");

		assertThatThrownBy(() -> service(afterRemoval).verify(oldToken)).isInstanceOf(JwtException.class);
	}

	@Test
	void newTokensAreSignedByTheCurrentKeyOnly() {
		JwtKeys oldKeys = JwtKeys.generate("old");
		JwtKeys rotated = JwtKeys.generate("new", List.of(oldKeys.publicKey()));
		String token = service(rotated).generateToken(USER);

		assertThatThrownBy(() -> service(oldKeys).verify(token)).isInstanceOf(JwtException.class);
	}

	@Test
	void anExpiredTokenStaysExpiredUnderThePreviousKeyToo() {
		JwtKeys oldKeys = JwtKeys.generate("old");
		String token = new JwtService(oldKeys, -1_000).generateToken(USER);

		assertThatThrownBy(() -> service(JwtKeys.generate("new", List.of(oldKeys.publicKey()))).verify(token))
				.isInstanceOf(ExpiredJwtException.class);
	}

}
