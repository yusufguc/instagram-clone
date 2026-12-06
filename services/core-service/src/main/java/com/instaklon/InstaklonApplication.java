package com.instaklon;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

// Every request is authenticated by JwtAuthenticationFilter against identity-service's key set, so there is no user store.
// Without this exclusion Spring Boot invents an in-memory user with a random password and logs it at startup, which
// reads like a hole in the security setup and is not one: nothing can sign in with it.
@SpringBootApplication(excludeName = "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration")
public class InstaklonApplication {

	public static void main(String[] args) {
		SpringApplication.run(InstaklonApplication.class, args);
	}

}
