package com.instaklon.common.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import io.jsonwebtoken.security.SignatureException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.util.Date;
import java.util.function.Function;

@Service
public class JwtService {

	private final SecretKey signingKey;
	// During a key rotation, tokens signed under the old secret stay valid until they expire.
	private final SecretKey previousKey;
	private final long accessExpirationMs;

	public JwtService(@Value("${jwt.secret}") String secret,
			@Value("${jwt.previous-secret:}") String previousSecret,
			@Value("${jwt.access-expiration-ms}") long accessExpirationMs) {
		this.signingKey = Keys.hmacShaKeyFor(secret.getBytes());
		this.previousKey = previousSecret.isBlank() ? null : Keys.hmacShaKeyFor(previousSecret.getBytes());
		this.accessExpirationMs = accessExpirationMs;
	}

	public String generateToken(UserDetails userDetails) {
		Date now = new Date();
		Date expiry = new Date(now.getTime() + accessExpirationMs);

		return Jwts.builder()
				.subject(userDetails.getUsername())
				.issuedAt(now)
				.expiration(expiry)
				.signWith(signingKey)
				.compact();
	}

	public String extractEmail(String token) {
		return extractClaim(token, Claims::getSubject);
	}

	public boolean isTokenValid(String token, UserDetails userDetails) {
		String email = extractEmail(token);
		return email.equals(userDetails.getUsername()) && !isTokenExpired(token);
	}

	private boolean isTokenExpired(String token) {
		return extractClaim(token, Claims::getExpiration).before(new Date());
	}

	private <T> T extractClaim(String token, Function<Claims, T> claimsResolver) {
		try {
			return claimsResolver.apply(parse(token, signingKey));
		}
		catch (SignatureException e) {
			if (previousKey == null) {
				throw e;
			}
			return claimsResolver.apply(parse(token, previousKey));
		}
	}

	private static Claims parse(String token, SecretKey key) {
		return Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
	}

}
