package com.instaklon.moderationservice.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;

import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.RateLimitReachedException;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.util.DefaultResourceRetriever;

import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Who may call the admin API (ADR-0012). The tokens are identity-service's (RS256, ADR-0010), checked against the key set it
 * publishes; the role is a claim of the token, so nothing is looked up per request. Answers match core-service's: 401
 * with an empty body (the frontend refreshes on a bare 401), 403 for a signed-in user who is not an admin.
 */
@Configuration
@EnableMethodSecurity
class SecurityConfig {

	static final String ISSUER = "instaklon";

	@Bean
	SecurityFilterChain securityFilterChain(HttpSecurity http, JwtDecoder decoder) throws Exception {
		http
				.csrf(csrf -> csrf.disable())
				.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.authorizeHttpRequests(auth -> auth
						// Actuator lives on the management port, which is not routed: there it needs no token. The
						// matcher is the actuator's own, so on the public port it matches nothing and /actuator/** falls
						// through to "authenticated".
						.requestMatchers(EndpointRequest.toAnyEndpoint()).permitAll()
						// The API document, as core-service's is: the frontend's type generator fetches it without a token.
						.requestMatchers("/v3/api-docs", "/v3/api-docs/**").permitAll()
						.requestMatchers("/api/admin/**").hasRole("ADMIN")
						.anyRequest().authenticated())
				.oauth2ResourceServer(resourceServer -> resourceServer
						.jwt(jwt -> jwt.decoder(decoder).jwtAuthenticationConverter(roleFromClaim()))
						.authenticationEntryPoint(rejection()));
		return http.build();
	}

	/** core-service puts the role in a claim of its own ("role": "ADMIN"), not in "scope". */
	private static JwtAuthenticationConverter roleFromClaim() {
		JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
		converter.setJwtGrantedAuthoritiesConverter(jwt -> {
			String role = jwt.getClaimAsString("role");
			return role == null ? List.of() : List.of(new SimpleGrantedAuthority("ROLE_" + role));
		});
		return converter;
	}

	/**
	 * An empty 401, as core-service answers. A token that cannot be checked because the key set is unreachable is not the
	 * caller's fault and must not end their session: that is a 503, which the frontend does not treat as "signed out".
	 */
	private static AuthenticationEntryPoint rejection() {
		return (request, response, ex) -> response.setStatus(ex instanceof AuthenticationServiceException
				? HttpStatus.SERVICE_UNAVAILABLE.value() : HttpStatus.UNAUTHORIZED.value());
	}

	@Bean
	JwtDecoder accessTokenDecoder(@Value("${moderation.auth.jwks-uri}") String jwksUri,
			@Value("${moderation.auth.jwks-min-refetch-interval}") Duration minRefetchInterval,
			@Value("${moderation.auth.jwks-cache-ttl}") Duration cacheTtl) {
		// Spring's own withJwkSetUri decoder fetches the key set again for EVERY token with an unknown key id, so a stream of
		// made-up ids would be a stream of requests to core-service. Nimbus's source takes the same refetch, at most once per
		// minRefetchInterval, and keeps the cached set for cacheTtl (a dropped key is not trusted for ever).
		JWKSource<SecurityContext> keys = JWKSourceBuilder.create(url(jwksUri), new DefaultResourceRetriever(2_000, 2_000))
				.cache(cacheTtl.toMillis(), 2_000)
				.rateLimited(minRefetchInterval.toMillis())
				.outageTolerant(cacheTtl.toMillis())
				.refreshAheadCache(false)
				.build();
		NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSource(unknownKeyIsNotAnOutage(keys)).jwsAlgorithm(SignatureAlgorithm.RS256).build();
		// Zero skew, like core-service's parser: a token is dead the moment its exp passes.
		decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<Jwt>(
				new JwtTimestampValidator(Duration.ZERO), new JwtIssuerValidator(ISSUER)));
		return decoder;
	}

	private static URL url(String uri) {
		try {
			return URI.create(uri).toURL();
		}
		catch (MalformedURLException e) {
			throw new IllegalArgumentException("moderation.auth.jwks-uri is not a URL: " + uri, e);
		}
	}

	/**
	 * Once a key set was fetched, "too soon to fetch again" means the key id is simply unknown: no key, so the token is
	 * invalid (401). Before any fetch succeeded nobody can tell, which stays an error (503), not a verdict on the token.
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
