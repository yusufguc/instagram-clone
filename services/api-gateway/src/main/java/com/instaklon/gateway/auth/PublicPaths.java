package com.instaklon.gateway.auth;

import org.springframework.security.web.server.util.matcher.NegatedServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.OrServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers;
import org.springframework.web.cors.reactive.CorsUtils;

/**
 * The paths that need no token at the edge. The routed ones are the permitAll list of the services behind the gateway for the
 * paths it routes: /api/auth/** is identity-service's since ADR-0017 step 4b (the monolith's own list still has it until
 * step 5), Swagger and the API docs are the monolith's; when those lists change, this one must.
 * Everything else under /api needs a valid token, and anything the gateway does not route falls through to its 404.
 */
final class PublicPaths {

	static final String API = "/api/**";

	private static final String[] MONOLITH_PERMIT_ALL = {
			"/api/auth/**", "/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**"
	};

	private PublicPaths() {
	}

	/**
	 * Matches a request the gateway answers without looking at a token: a path the monolith permits, a path that is not
	 * routed at all, and CORS preflights (browsers send those without credentials; the CORS filter answers them).
	 */
	static ServerWebExchangeMatcher matcher() {
		ServerWebExchangeMatcher preflight = exchange -> CorsUtils.isPreFlightRequest(exchange.getRequest())
				? ServerWebExchangeMatcher.MatchResult.match()
				: ServerWebExchangeMatcher.MatchResult.notMatch();
		return new OrServerWebExchangeMatcher(
				ServerWebExchangeMatchers.pathMatchers(MONOLITH_PERMIT_ALL),
				new NegatedServerWebExchangeMatcher(ServerWebExchangeMatchers.pathMatchers(API)),
				preflight);
	}

}
