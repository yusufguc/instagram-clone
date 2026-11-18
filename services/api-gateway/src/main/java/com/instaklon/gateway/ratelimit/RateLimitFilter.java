package com.instaklon.gateway.ratelimit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.filter.ratelimit.RateLimiter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;

/**
 * The request limiter at the edge (ADR-0011): a token bucket per signed-in user (the token's subject, which the edge
 * has just verified), or per client address for everyone else. It is Spring Cloud Gateway's own RedisRateLimiter; the
 * stock RequestRateLimiter filter is not used because it answers an empty 429 without Retry-After and takes one
 * limit per route, while the monolith's 429 has a JSON body and a Retry-After and the two kinds of caller need
 * different limits. When Redis fails the limiter lets the request through (RedisRateLimiter's own behaviour).
 */
@Component
class RateLimitFilter implements GlobalFilter, Ordered {

	private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

	private record Caller(String key, Limit limit) {
	}

	private final Limit user;
	private final Limit address;
	private final ClientAddress clientAddress;

	RateLimitFilter(Limit user, Limit address, ClientAddress clientAddress) {
		this.user = user;
		this.address = address;
		this.clientAddress = clientAddress;
	}

	@Override
	public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
		return caller(exchange)
				.flatMap(caller -> caller.limit().limiter().isAllowed(caller.limit().name(), caller.key())
						.flatMap(response -> {
							if (response.isAllowed()) {
								return chain.filter(exchange);
							}
							log.debug("Refusing {}", caller.key());
							return refuse(exchange, caller.limit(), response);
						}));
	}

	private Mono<Caller> caller(ServerWebExchange exchange) {
		return ReactiveSecurityContextHolder.getContext()
				.map(SecurityContext::getAuthentication)
				.filter(RateLimitFilter::isUser)
				.map(authentication -> new Caller("user:" + authentication.getName(), user))
				.switchIfEmpty(Mono.fromSupplier(() -> new Caller("ip:" + clientAddress.of(exchange.getRequest()), address)));
	}

	private static boolean isUser(Authentication authentication) {
		return authentication != null && authentication.isAuthenticated() && !(authentication instanceof AnonymousAuthenticationToken);
	}

	private Mono<Void> refuse(ServerWebExchange exchange, Limit limit, RateLimiter.Response response) {
		var out = exchange.getResponse();
		out.setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
		out.getHeaders().setContentType(MediaType.APPLICATION_JSON);
		response.getHeaders().forEach(out.getHeaders()::add);
		out.getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(limit.secondsUntilAToken()));
		byte[] body = "{\"error\":\"too many requests, try again later\"}".getBytes(StandardCharsets.UTF_8);
		DataBuffer buffer = out.bufferFactory().wrap(body);
		return out.writeWith(Mono.just(buffer));
	}

	@Override
	public int getOrder() {
		// Before the route is run, after the route is chosen.
		return -1;
	}

}
