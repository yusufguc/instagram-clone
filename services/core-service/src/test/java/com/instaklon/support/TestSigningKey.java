package com.instaklon.support;

import com.instaklon.user.Role;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import java.util.Date;

/**
 * A test-only RSA signing key standing in for identity-service's: tokens carry the claims identity issues (iss
 * {@code instaklon}, sub = user id, email, role, iat, exp; RS256; a kid in the header). It exists only in src/test: the
 * application under test has no key of its own and verifies against a published key set (see {@link TestIdentity}).
 */
public final class TestSigningKey {

	/** identity's access-token lifetime. */
	public static final long ACCESS_TOKEN_LIFETIME_MS = 900_000;

	private final RSAKey key;

	private TestSigningKey(RSAKey key) {
		this.key = key;
	}

	/** A new 2048-bit key. A null kid means the key's thumbprint, which is what identity does when none is configured. */
	public static TestSigningKey generate(String kid) {
		try {
			RSAKeyGenerator generator = new RSAKeyGenerator(2048);
			generator.keyUse(KeyUse.SIGNATURE).algorithm(JWSAlgorithm.RS256);
			if (kid != null) {
				generator.keyID(kid);
			}
			else {
				generator.keyIDFromThumbprint(true);
			}
			return new TestSigningKey(generator.generate());
		}
		catch (JOSEException e) {
			throw new IllegalStateException(e);
		}
	}

	public String kid() {
		return key.getKeyID();
	}

	/** The key set as identity publishes it: public parameters only. */
	public JWKSet publicKeySet() {
		return new JWKSet(key.toPublicJWK());
	}

	public String publicKeySetJson() {
		return publicKeySet().toString();
	}

	/** A valid access token for these claims, issued now and good for {@link #ACCESS_TOKEN_LIFETIME_MS}. */
	public String accessToken(long userId, String email, Role role) {
		long now = System.currentTimeMillis();
		return accessToken(userId, email, role, new Date(now), new Date(now + ACCESS_TOKEN_LIFETIME_MS));
	}

	public String accessToken(long userId, String email, Role role, Date issuedAt, Date expiresAt) {
		return sign(new JWTClaimsSet.Builder().issuer("instaklon").subject(String.valueOf(userId)).claim("email", email)
				.claim("role", role.name()).issueTime(issuedAt).expirationTime(expiresAt).build());
	}

	/** An access token that expired a minute ago (issued ten minutes ago, so its exp does not precede its iat). */
	public String expiredToken(long userId, String email, Role role) {
		long now = System.currentTimeMillis();
		return accessToken(userId, email, role, new Date(now - 600_000), new Date(now - 60_000));
	}

	/** Any claims, signed RS256 with this key's kid: for the tokens a verifier must refuse. */
	public String sign(JWTClaimsSet claims) {
		try {
			SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
			jwt.sign(new RSASSASigner(key));
			return jwt.serialize();
		}
		catch (JOSEException e) {
			throw new IllegalStateException(e);
		}
	}

}
