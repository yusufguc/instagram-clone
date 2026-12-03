package com.instaklon.identity.security;

import com.instaklon.identity.user.Role;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.MalformedJwtException;
import io.jsonwebtoken.security.SignatureException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.security.interfaces.RSAPublicKey;
import java.util.Date;

/**
 * Signs and verifies access tokens (ADR-0010): RS256, with id, email and role as claims, so a request is authenticated
 * from the token alone. Anything that is not an RS256 token of ours, unexpired and from our issuer is a JwtException.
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

	public TokenClaims verify(String token) {
		Jws<Claims> jws = parse(token);
		if (!Jwts.SIG.RS256.getId().equals(jws.getHeader().getAlgorithm())) {
			throw new MalformedJwtException("unexpected algorithm " + jws.getHeader().getAlgorithm());
		}
		Claims claims = jws.getPayload();
		try {
			String email = claims.get("email", String.class);
			if (email == null) {
				throw new MalformedJwtException("no email claim");
			}
			return new TokenClaims(Long.valueOf(claims.getSubject()), email, Role.valueOf(claims.get("role", String.class)));
		}
		catch (IllegalArgumentException | NullPointerException e) {
			throw new MalformedJwtException("the id or role claim is missing or invalid", e);
		}
	}

	/** The current key first; a token signed by a rotated-out key matches one of the previous public keys. */
	private Jws<Claims> parse(String token) {
		SignatureException lastMismatch = null;
		for (RSAPublicKey key : keys.verificationKeys()) {
			try {
				return Jwts.parser().verifyWith(key).requireIssuer(ISSUER).build().parseSignedClaims(token);
			}
			catch (SignatureException e) {
				lastMismatch = e;
			}
		}
		throw lastMismatch != null ? lastMismatch : new JwtException("no verification key");
	}

}
