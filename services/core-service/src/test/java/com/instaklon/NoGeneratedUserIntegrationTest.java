package com.instaklon;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.security.core.userdetails.UserDetailsService;

import static org.assertj.core.api.Assertions.assertThat;

/** Tokens are verified with identity-service's key set; Spring Boot must not add a user store with a generated password. */
class NoGeneratedUserIntegrationTest extends IntegrationTestBase {

	@Autowired
	ApplicationContext context;

	@Test
	void noUserDetailsServiceIsCreated() {
		assertThat(context.getBeansOfType(UserDetailsService.class)).isEmpty();
	}

}
