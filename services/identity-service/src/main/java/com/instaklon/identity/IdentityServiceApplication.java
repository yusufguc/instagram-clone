package com.instaklon.identity;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Owns accounts and sessions (ADR-0017): registration, sign-in, refresh-token rotation, the RS256 access tokens and their
 * key set. Nothing routes here yet (step 4 switches the gateway), so the monolith still serves the same API.
 */
@SpringBootApplication
public class IdentityServiceApplication {

	public static void main(String[] args) {
		SpringApplication.run(IdentityServiceApplication.class, args);
	}

}
