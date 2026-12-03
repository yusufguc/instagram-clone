package com.instaklon.common.security;

import com.instaklon.user.Role;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The filter is built from a token verifier alone (a key set, not a database): it has no repository or cache to ask, so authenticating a request
 * cannot cost a database or Redis call. Everything it knows about the caller comes from the verified claims.
 */
class JwtAuthenticationFilterTest {

	private final JwtKeys keys = JwtKeys.generate("k1");
	private final JwtService jwt = new JwtService(keys, 900_000);
	private final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(TestVerifiers.over(keys));

	@AfterEach
	void clear() {
		SecurityContextHolder.clearContext();
	}

	private Authentication run(String authorization) throws Exception {
		return run(filter, authorization, new MockHttpServletResponse());
	}

	private static Authentication run(JwtAuthenticationFilter filter, String authorization, MockHttpServletResponse response)
			throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest();
		if (authorization != null) {
			request.addHeader("Authorization", authorization);
		}
		filter.doFilter(request, response, new MockFilterChain());
		return SecurityContextHolder.getContext().getAuthentication();
	}

	@Test
	void thePrincipalComesFromTheClaims() throws Exception {
		String token = jwt.generateToken(new UserPrincipal(5L, "c@example.com", Role.ADMIN));

		Authentication auth = run("Bearer " + token);

		UserPrincipal principal = (UserPrincipal) auth.getPrincipal();
		assertThat(principal.getUserId()).isEqualTo(5L);
		assertThat(principal.getUsername()).isEqualTo("c@example.com");
		assertThat(auth.getAuthorities()).extracting(Object::toString).containsExactly("ROLE_ADMIN");
	}

	@Test
	void aBadTokenLeavesTheRequestAnonymous() throws Exception {
		assertThat(run("Bearer not-a-token")).isNull();
	}

	@Test
	void noHeaderLeavesTheRequestAnonymous() throws Exception {
		assertThat(run(null)).isNull();
	}

	@Test
	void aTokenOfAnotherKeyLeavesTheRequestAnonymous() throws Exception {
		String foreign = new JwtService(JwtKeys.generate("k1"), 900_000).generateToken(new UserPrincipal(5L, "c@example.com", Role.ADMIN));

		assertThat(run("Bearer " + foreign)).isNull();
	}

	@Test
	void anExpiredTokenLeavesTheRequestAnonymous() throws Exception {
		long now = System.currentTimeMillis();
		String expired = io.jsonwebtoken.Jwts.builder().header().keyId(keys.kid()).and().issuer("instaklon").subject("5")
				.claim("email", "c@example.com").claim("role", "USER").issuedAt(new java.util.Date(now - 600_000))
				.expiration(new java.util.Date(now - 60_000)).signWith(keys.signingKey(), io.jsonwebtoken.Jwts.SIG.RS256).compact();

		assertThat(run("Bearer " + expired)).isNull();
	}

	@Test
	void aTokenThatCannotBeCheckedBecauseTheKeySetIsUnreachableIsA503NotAVerdict() throws Exception {
		// Nothing listens on port 1: the key set cannot be fetched, which says nothing about the token.
		JwtAuthenticationFilter unreachable = new JwtAuthenticationFilter(AccessTokenVerifier.overJwksUri(
				() -> "http://127.0.0.1:1/.well-known/jwks.json", java.time.Duration.ofSeconds(5), java.time.Duration.ofMinutes(5)));
		MockHttpServletResponse response = new MockHttpServletResponse();

		Authentication auth = run(unreachable, "Bearer " + jwt.generateToken(new UserPrincipal(5L, "c@example.com", Role.USER)), response);

		assertThat(auth).isNull();
		assertThat(response.getStatus()).isEqualTo(503);
	}

}
