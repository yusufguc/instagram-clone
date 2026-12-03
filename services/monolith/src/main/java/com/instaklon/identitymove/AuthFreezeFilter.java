package com.instaklon.identitymove;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * While {@link AuthFreeze} is on, every request under {@code /api/auth/} gets 503 with a Retry-After and the usual JSON error
 * body ({@code {"error": ...}}). It is a filter, not a check in the controller, so an invalid body or a rate limit cannot answer
 * differently while the freeze is on. The frontend treats 5xx on refresh as "unreachable" and keeps the session.
 */
@Component
public class AuthFreezeFilter extends OncePerRequestFilter {

	static final String BODY = "{\"error\":\"sign-in and registration are paused for a moment, try again shortly\"}";

	private final AuthFreeze freeze;

	public AuthFreezeFilter(AuthFreeze freeze) {
		this.freeze = freeze;
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		String path = request.getRequestURI();
		return !(path.equals("/api/auth") || path.startsWith("/api/auth/"));
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		if (!freeze.isFrozen()) {
			chain.doFilter(request, response);
			return;
		}
		response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
		response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(freeze.retryAfterSeconds()));
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		response.setCharacterEncoding(StandardCharsets.UTF_8.name());
		response.getWriter().write(BODY);
	}

}
