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
 * The filter is built from a JwtService alone: it has no repository or cache to ask, so authenticating a request
 * cannot cost a database or Redis call. Everything it knows about the caller comes from the verified claims.
 */
class JwtAuthenticationFilterTest {

	private final JwtService jwt = new JwtService(JwtKeys.generate("k1"), 900_000);
	private final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwt);

	@AfterEach
	void clear() {
		SecurityContextHolder.clearContext();
	}

	private Authentication run(String authorization) throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest();
		if (authorization != null) {
			request.addHeader("Authorization", authorization);
		}
		filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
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

}
