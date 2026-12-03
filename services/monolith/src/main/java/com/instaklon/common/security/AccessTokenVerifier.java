package com.instaklon.common.security;

import com.instaklon.user.Role;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.jwk.source.RateLimitReachedException;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.util.DefaultResourceRetriever;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * Verifies access tokens the way every other service does (ADR-0017 step 3): against the key set at a JWKS URI, RS256 only,
 * issuer {@code instaklon}, no clock skew. Today that URI is this application's own (it still signs), after the switch it
 * is identity-service's; nothing here changes then.
 *
 * A token that is not valid is a {@link BadJwtException}. Any other {@link JwtException} means the token could not be
 * checked (the key set is unreachable and nothing is cached): not the caller's fault, so not a verdict on the token.
 */
public class AccessTokenVerifier {

	static final String ISSUER = "instaklon";

	private final Supplier<JwtDecoder> decoder;

	/** For tests and callers with a key source at hand. */
	public AccessTokenVerifier(JWKSource<SecurityContext> keys) {
		JwtDecoder built = decoderOver(keys);
		this.decoder = () -> built;
	}

	private AccessTokenVerifier(Supplier<JwtDecoder> decoder) {
		this.decoder = decoder;
	}

	/**
	 * The URI is resolved on the first token, not at startup: its default is this application's own address, whose port
	 * is only known once the web server runs.
	 */
	public static AccessTokenVerifier overJwksUri(Supplier<String> jwksUri, Duration minRefetchInterval, Duration cacheTtl) {
		return new AccessTokenVerifier(new Supplier<>() {
			private JwtDecoder built;

			@Override
			public synchronized JwtDecoder get() {
				if (built == null) {
					// Spring's own withJwkSetUri decoder fetches the key set again for EVERY token with an unknown key id, so a
					// stream of made-up ids would be a stream of requests. Nimbus's source takes the same refetch at most once
					// per minRefetchInterval and trusts a fetched set for cacheTtl (a dropped key is not trusted for ever).
					JWKSource<SecurityContext> keys = JWKSourceBuilder.create(url(jwksUri.get()), new DefaultResourceRetriever(2_000, 2_000))
							.cache(cacheTtl.toMillis(), 2_000)
							.rateLimited(minRefetchInterval.toMillis())
							.outageTolerant(cacheTtl.toMillis())
							.refreshAheadCache(false)
							.build();
					built = decoderOver(keys);
				}
				return built;
			}
		});
	}

	public TokenClaims verify(String token) {
		Jwt jwt = decoder.get().decode(token);
		try {
			String email = jwt.getClaimAsString("email");
			if (email == null) {
				throw new BadJwtException("no email claim");
			}
			return new TokenClaims(Long.valueOf(jwt.getSubject()), email, Role.valueOf(jwt.getClaimAsString("role")));
		}
		catch (IllegalArgumentException | NullPointerException e) {
			throw new BadJwtException("the id or role claim is missing or invalid", e);
		}
	}

	private static JwtDecoder decoderOver(JWKSource<SecurityContext> keys) {
		NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSource(unknownKeyIsNotAnOutage(keys))
				.jwsAlgorithm(SignatureAlgorithm.RS256).build();
		decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<Jwt>(
				new JwtTimestampValidator(Duration.ZERO), new JwtIssuerValidator(ISSUER)));
		return decoder;
	}

	private static URL url(String uri) {
		try {
			return URI.create(uri).toURL();
		}
		catch (MalformedURLException | IllegalArgumentException e) {
			throw new IllegalArgumentException("app.auth.jwks-uri is not a URL: " + uri, e);
		}
	}

	/**
	 * Once a key set was fetched, "too soon to fetch again" means the key id is simply unknown: no key, so the token is
	 * invalid. Before any fetch succeeded nobody can tell, which stays an error, not a verdict on the token.
	 */
	private static JWKSource<SecurityContext> unknownKeyIsNotAnOutage(JWKSource<SecurityContext> keys) {
		AtomicBoolean fetched = new AtomicBoolean();
		return (selector, context) -> {
			try {
				List<JWK> found = keys.get(selector, context);
				fetched.set(true);
				return found;
			}
			catch (RateLimitReachedException e) {
				if (fetched.get()) {
					return List.of();
				}
				throw e;
			}
		};
	}

}
