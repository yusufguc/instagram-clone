package com.instaklon.identity;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Owns accounts and sessions (ADR-0017): registration, sign-in, refresh-token rotation, the RS256 access tokens and their
 * key set. The gateway sends /api/auth/** and the key set request here; core-service and the other services verify the
 * tokens it issues with that key set and never see a password or a refresh token.
 */
@SpringBootApplication
public class IdentityServiceApplication {

	public static void main(String[] args) {
		SpringApplication.run(IdentityServiceApplication.class, args);
	}

}
