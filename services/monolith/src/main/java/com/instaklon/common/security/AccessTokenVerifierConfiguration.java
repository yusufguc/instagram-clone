package com.instaklon.common.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
public class AccessTokenVerifierConfiguration {

	@Bean
	public AccessTokenVerifier accessTokenVerifier(@Value("${app.auth.jwks-uri:}") String jwksUri,
			@Value("${app.auth.jwks-min-refetch-interval}") Duration minRefetchInterval,
			@Value("${app.auth.jwks-cache-ttl}") Duration cacheTtl) {
		String uri = requireJwksUri(jwksUri);
		return AccessTokenVerifier.overJwksUri(() -> uri, minRefetchInterval, cacheTtl);
	}

	/**
	 * This application no longer signs tokens (ADR-0017 step 5), so there is no key set of its own to fall back on: without
	 * a URI it could not verify anything, and starting anyway would answer 401 to everybody. Fail at startup instead.
	 */
	static String requireJwksUri(String jwksUri) {
		if (jwksUri == null || jwksUri.isBlank()) {
			throw new IllegalStateException("app.auth.jwks-uri (INSTAKLON_JWKS_URI) is not set: it must be the address of "
					+ "identity-service's key set, for example http://identity-service:8086/.well-known/jwks.json. "
					+ "This application does not sign tokens and has no key set of its own to verify them with.");
		}
		return jwksUri.trim();
	}

}
