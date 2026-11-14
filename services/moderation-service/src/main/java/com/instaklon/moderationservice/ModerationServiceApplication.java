package com.instaklon.moderationservice;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Deliberately not under {@code com.instaklon}: the base package of the monolith. The outbox library finds its own
 * entity and repository whatever the application's package is, and this service is the proof.
 */
@SpringBootApplication
public class ModerationServiceApplication {

	public static void main(String[] args) {
		SpringApplication.run(ModerationServiceApplication.class, args);
	}

}
