package com.instaklon.notificationservice;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;

import java.util.Base64;
import java.util.Date;
import java.util.UUID;

/** Access tokens as identity-service issues them (ADR-0010), and the ways one can be wrong. */
final class Tokens {

	private Tokens() {
	}

	static RSAKey newKey() {
		try {
			return new RSAKeyGenerator(2048).keyID(UUID.randomUUID().toString()).generate();
		}
		catch (JOSEException e) {
			throw new IllegalStateException(e);
		}
	}

	private static final RSAKey FLOOD_KEY = newKey();

	/** A key with a fresh id on every call but the same key material: cheap to mint a thousand unknown key ids. */
	static RSAKey newKeyFast() {
		return new RSAKey.Builder(FLOOD_KEY).keyID(UUID.randomUUID().toString()).build();
	}

	static JWTClaimsSet.Builder claims(String sub) {
		return claims(sub, "USER");
	}

	static JWTClaimsSet.Builder claims(String sub, String role) {
		return new JWTClaimsSet.Builder().issuer("instaklon").subject(sub).claim("email", sub + "@example.com")
				.claim("role", role).issueTime(new Date()).expirationTime(new Date(System.currentTimeMillis() + 900_000));
	}

	static String valid(RSAKey key, String sub) {
		return rs256(key, claims(sub).build());
	}

	static String admin(RSAKey key, String sub) {
		return rs256(key, claims(sub, "ADMIN").build());
	}

	static String rs256(RSAKey key, JWTClaimsSet claims) {
		try {
			SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
			jwt.sign(new RSASSASigner(key));
			return jwt.serialize();
		}
		catch (JOSEException e) {
			throw new IllegalStateException(e);
		}
	}

	static String expired(RSAKey key, String sub) {
		return rs256(key, claims(sub).expirationTime(new Date(System.currentTimeMillis() - 1_000)).build());
	}

	static String wrongIssuer(RSAKey key, String sub) {
		return rs256(key, claims(sub).issuer("someone-else").build());
	}

	/** A valid token whose payload was swapped for another user's after signing. */
	static String tampered(RSAKey key, String sub) {
		String[] parts = valid(key, sub).split("\\.");
		String payload = new String(Base64.getUrlDecoder().decode(parts[1])).replace("\"role\":\"USER\"", "\"role\":\"ADMIN\"");
		return parts[0] + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes()) + "." + parts[2];
	}

	/** HS256 with the key id of a real key: the algorithm-confusion attempt. */
	static String hs256(RSAKey key, String sub) {
		try {
			SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).keyID(key.getKeyID()).build(), claims(sub).build());
			jwt.sign(new MACSigner("0123456789abcdef0123456789abcdef0123456789abcdef"));
			return jwt.serialize();
		}
		catch (JOSEException e) {
			throw new IllegalStateException(e);
		}
	}

	static String unsigned(String sub) {
		return new PlainJWT(claims(sub).build()).serialize();
	}

}
