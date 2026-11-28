package com.instaklon.mediaservice;

import com.instaklon.outbox.OutboxAutoConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * libs/outbox is on the classpath for its Kafka wire format and error handler (ADR-0006). This service produces no
 * events, so the outbox itself (relay, entity, table) is switched off, as in notification-service.
 */
@SpringBootApplication(exclude = OutboxAutoConfiguration.class)
public class MediaServiceApplication {

	public static void main(String[] args) {
		SpringApplication.run(MediaServiceApplication.class, args);
	}

}
