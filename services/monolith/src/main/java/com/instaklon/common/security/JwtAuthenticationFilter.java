package com.instaklon.common.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;

/**
 * Authenticates from the token alone: id, email and role are claims of a signed token (ADR-0010), so no user is
 * looked up per request. The price is that a role change applies when the next token is issued. The signature is checked
 * against the key set at a JWKS URI (ADR-0017 step 3). A token that is not valid leaves the request anonymous (401 where a
 * login is needed); a token that cannot be checked because the key set is unreachable is a 503, which the frontend does not
 * take for "signed out", as notification-service answers.
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

	private static final String BEARER_PREFIX = "Bearer ";

	private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationFilter.class);

	private final AccessTokenVerifier verifier;

	public JwtAuthenticationFilter(AccessTokenVerifier verifier) {
		this.verifier = verifier;
	}

	@Override
	protected void doFilterInternal(@NonNull HttpServletRequest request,
			@NonNull HttpServletResponse response,
			@NonNull FilterChain filterChain) throws ServletException, IOException {
		String authHeader = request.getHeader("Authorization");

		if (authHeader == null || !authHeader.startsWith(BEARER_PREFIX)) {
			filterChain.doFilter(request, response);
			return;
		}

		try {
			TokenClaims claims = verifier.verify(authHeader.substring(BEARER_PREFIX.length()));

			if (SecurityContextHolder.getContext().getAuthentication() == null) {
				UserDetails userDetails = new UserPrincipal(claims.userId(), claims.email(), claims.role());
				UsernamePasswordAuthenticationToken authToken =
						new UsernamePasswordAuthenticationToken(userDetails, null, userDetails.getAuthorities());
				authToken.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
				SecurityContextHolder.getContext().setAuthentication(authToken);
			}
		}
		catch (BadJwtException ex) {
			SecurityContextHolder.clearContext();
		}
		catch (JwtException ex) {
			SecurityContextHolder.clearContext();
			log.warn("could not check an access token (is the key set at app.auth.jwks-uri reachable?): {}", ex.toString());
			response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
			return;
		}

		filterChain.doFilter(request, response);
	}

}
