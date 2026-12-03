package com.instaklon.common.security;

import io.jsonwebtoken.Jwts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Date;

/**
 * Signs access tokens (ADR-0010): RS256, with id, email and role as claims, so a request is authenticated from the token
 * alone. Verifying is {@link AccessTokenVerifier}'s job, through the key set the issuer publishes (ADR-0017 step 3).
 */
@Service
public class JwtService {

	static final String ISSUER = "instaklon";

	private final JwtKeys keys;
	private final long accessExpirationMs;

	public JwtService(JwtKeys keys, @Value("${jwt.access-expiration-ms}") long accessExpirationMs) {
		this.keys = keys;
		this.accessExpirationMs = accessExpirationMs;
	}

	public String generateToken(UserPrincipal user) {
		Date now = new Date();

		return Jwts.builder()
				.header().keyId(keys.kid()).and()
				.issuer(ISSUER)
				.subject(String.valueOf(user.getUserId()))
				.claim("email", user.getUsername())
				.claim("role", user.getRole().name())
				.issuedAt(now)
				.expiration(new Date(now.getTime() + accessExpirationMs))
				.signWith(keys.signingKey(), Jwts.SIG.RS256)
				.compact();
	}

}
