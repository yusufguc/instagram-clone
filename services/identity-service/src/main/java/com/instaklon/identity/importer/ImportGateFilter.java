package com.instaklon.identity.importer;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * While the {@link ImportGate} is closed, every /api/auth/** request answers 503 with Retry-After and a JSON body, as the monolith's
 * freeze does, so the frontend keeps the session ("unreachable", not "signed out"). The key set, the API document and the actuator
 * are not touched.
 */
@Component
public class ImportGateFilter extends OncePerRequestFilter {

	static final String MESSAGE = "accounts are being moved to this service, try again shortly";

	private final ImportGate gate;

	public ImportGateFilter(ImportGate gate) {
		this.gate = gate;
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		String path = request.getRequestURI();
		return !(path.equals("/api/auth") || path.startsWith("/api/auth/"));
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		if (gate.isOpen()) {
			chain.doFilter(request, response);
			return;
		}
		response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
		response.setHeader(HttpHeaders.RETRY_AFTER, "5");
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		response.setCharacterEncoding(StandardCharsets.UTF_8.name());
		response.getWriter().write("{\"error\":\"" + MESSAGE + "\"}");
	}

}
