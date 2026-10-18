package com.instaklon.user;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.OptionalLong;

/**
 * A refresh token is {@code <row id>.<proof>}, where the proof is an HMAC of the row's id and a random nonce under
 * a key derived from the server's secret. The database stores the nonce, never the token, so a copy of it (a
 * backup, a read-only injection) cannot be turned into a working token without the secret. Unlike a plain hash,
 * the server can still rebuild the token from the row, which the grace period for a lost reply relies on.
 */
@Component
public class RefreshTokenCodec {

	private static final int PROOF_LENGTH = 43; // 32 bytes, base64url, no padding
	private static final int MAX_ID_DIGITS = 18;
	private static final Base64.Encoder BASE64 = Base64.getUrlEncoder().withoutPadding();

	private final SecureRandom random = new SecureRandom();
	private final SecretKeySpec key;

	public RefreshTokenCodec(@Value("${jwt.secret}") String secret) {
		// Derived, so the raw signing secret of the access tokens is not used for anything else.
		this.key = new SecretKeySpec(hmac(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"),
				"instaklon/refresh-token/v1"), "HmacSHA256");
	}

	public String newNonce() {
		byte[] bytes = new byte[32];
		random.nextBytes(bytes);
		return BASE64.encodeToString(bytes);
	}

	public String issue(long id, String nonce) {
		return id + "." + proof(id, nonce);
	}

	/** The row a token claims to be for, or empty when it is not even shaped like a token. */
	public OptionalLong claimedId(String token) {
		if (token == null) {
			return OptionalLong.empty();
		}
		int dot = token.indexOf('.');
		if (dot < 1 || dot > MAX_ID_DIGITS || token.length() - dot - 1 != PROOF_LENGTH) {
			return OptionalLong.empty();
		}
		for (int i = 0; i < dot; i++) {
			if (token.charAt(i) < '0' || token.charAt(i) > '9') {
				return OptionalLong.empty();
			}
		}
		long id = Long.parseLong(token.substring(0, dot));
		return id > 0 ? OptionalLong.of(id) : OptionalLong.empty();
	}

	public boolean matches(String token, long id, String nonce) {
		if (token == null) {
			return false;
		}
		// constant time: how many characters were right must not show in how long the answer takes
		return MessageDigest.isEqual(issue(id, nonce).getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8));
	}

	private String proof(long id, String nonce) {
		return BASE64.encodeToString(hmac(key, id + ":" + nonce));
	}

	private static byte[] hmac(SecretKeySpec key, String message) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(key);
			return mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
		}
		catch (GeneralSecurityException e) {
			throw new IllegalStateException("HmacSHA256 is not available", e);
		}
	}

}
