package com.instaklon.common.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.time.Duration;

@Configuration
public class AccessTokenVerifierConfiguration {

	@Bean
	public AccessTokenVerifier accessTokenVerifier(Environment environment,
			@Value("${app.auth.jwks-uri:}") String jwksUri,
			@Value("${app.auth.jwks-min-refetch-interval}") Duration minRefetchInterval,
			@Value("${app.auth.jwks-cache-ttl}") Duration cacheTtl) {
		return AccessTokenVerifier.overJwksUri(() -> jwksUri.isBlank() ? ownJwksUri(environment) : jwksUri,
				minRefetchInterval, cacheTtl);
	}

	/** The default: this application's own key set, on the port it actually listens on. */
	private static String ownJwksUri(Environment environment) {
		String port = environment.getProperty("local.server.port", environment.getProperty("server.port", "8082"));
		return "http://localhost:" + port + "/.well-known/jwks.json";
	}

}
