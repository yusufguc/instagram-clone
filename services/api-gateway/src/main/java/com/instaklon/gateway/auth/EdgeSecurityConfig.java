package com.instaklon.gateway.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.config.GlobalCorsProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.ReactiveAuthenticationManager;
import org.springframework.security.oauth2.server.resource.authentication.JwtReactiveAuthenticationManager;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.security.web.server.savedrequest.NoOpServerRequestCache;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;
import org.springframework.web.util.pattern.PathPatternParser;

import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Authentication at the edge (ADR-0011). The gateway only learns who the caller is; what that caller may do stays with
 * core-service, which validates the same token again. Two chains: the public one lets through what core-service
 * permits without a token (and never looks at an Authorization header there, as core-service ignores a bad one on such a
 * path), the other requires a valid access token.
 */
@Configuration
class EdgeSecurityConfig {

	static final String ISSUER = "instaklon";

	@Bean
	@Order(1)
	SecurityWebFilterChain publicChain(ServerHttpSecurity http, CorsConfigurationSource cors) {
		return base(http, cors)
				.securityMatcher(PublicPaths.matcher())
				.authorizeExchange(exchanges -> exchanges.anyExchange().permitAll())
				.build();
	}

	@Bean
	@Order(2)
	SecurityWebFilterChain protectedChain(ServerHttpSecurity http, CorsConfigurationSource cors, ReactiveJwtDecoder decoder) {
		return base(http, cors)
				.authorizeExchange(exchanges -> exchanges.anyExchange().authenticated())
				.oauth2ResourceServer(resourceServer -> resourceServer
						.jwt(jwt -> jwt.authenticationManager(authenticationManager(decoder)))
						.authenticationEntryPoint(rejection()))
				.build();
	}

	/**
	 * Spring Security rethrows an AuthenticationServiceException (Spring's reading of "could not check the token") as a
	 * 500; it is turned into an exception of our own that the entry point answers with 503.
	 */
	private static ReactiveAuthenticationManager authenticationManager(ReactiveJwtDecoder decoder) {
		JwtReactiveAuthenticationManager manager = new JwtReactiveAuthenticationManager(decoder);
		return authentication -> manager.authenticate(authentication).onErrorMap(
				AuthenticationServiceException.class, e -> new KeysUnavailableException(e));
	}

	private static ServerHttpSecurity base(ServerHttpSecurity http, CorsConfigurationSource cors) {
		return http
				.csrf(ServerHttpSecurity.CsrfSpec::disable)
				.httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
				.formLogin(ServerHttpSecurity.FormLoginSpec::disable)
				.logout(ServerHttpSecurity.LogoutSpec::disable)
				.requestCache(cache -> cache.requestCache(NoOpServerRequestCache.getInstance()))
				.securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
				.cors(spec -> spec.configurationSource(cors));
	}

	/**
	 * 401 for a missing or bad token, with the {@code {"error": ...}} body every service uses (the frontend refreshes on
	 * the status, not on the body). A token that cannot be checked because the key set is unreachable is not the caller's
	 * fault and must not end their session: that is a 503, which the frontend does not treat as "signed out".
	 */
	private static ServerAuthenticationEntryPoint rejection() {
		return (exchange, ex) -> {
			boolean keysUnavailable = ex instanceof KeysUnavailableException;
			ServerHttpResponse response = exchange.getResponse();
			response.setStatusCode(keysUnavailable ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.UNAUTHORIZED);
			response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
			String message = keysUnavailable ? "service unavailable, try again later" : "missing or invalid access token";
			DataBuffer body = response.bufferFactory().wrap(("{\"error\":\"" + message + "\"}").getBytes(StandardCharsets.UTF_8));
			return response.writeWith(Mono.just(body));
		};
	}

	private static final class KeysUnavailableException extends org.springframework.security.core.AuthenticationException {

		KeysUnavailableException(Throwable cause) {
			super("The keys to check the token with are unavailable", cause);
		}

	}

	/** The gateway's own CORS rules (spring.cloud.gateway.server.webflux.globalcors) also apply to what security answers. */
	@Bean
	CorsConfigurationSource securityCorsConfiguration(GlobalCorsProperties properties) {
		UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource(PathPatternParser.defaultInstance);
		source.setCorsConfigurations(properties.getCorsConfigurations());
		return source;
	}

	@Bean
	ReactiveJwtDecoder accessTokenDecoder(@Value("${gateway.auth.jwks-uri}") String jwksUri,
			@Value("${gateway.auth.jwks-min-refetch-interval}") Duration minRefetchInterval,
			@Value("${gateway.auth.jwks-cache-ttl}") Duration cacheTtl) {
		RefreshingJwkSource keys = new RefreshingJwkSource(WebClient.create(), jwksUri, minRefetchInterval, cacheTtl, System::nanoTime);
		NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder.withJwkSource(keys)
				.jwsAlgorithm(SignatureAlgorithm.RS256)
				.build();
		// Zero skew, like core-service's parser: a token is dead the moment its exp passes.
		decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<Jwt>(
				new JwtTimestampValidator(Duration.ZERO), new JwtIssuerValidator(ISSUER)));
		// The decoder turns a failure to get keys into an IllegalStateException (a 500).
		return token -> decoder.decode(token).onErrorMap(
				e -> e instanceof IllegalStateException && e.getCause() instanceof JwkSetUnavailableException,
				e -> new JwtException("The keys to check the token with are unavailable", e));
	}

}
