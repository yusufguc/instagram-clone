package com.instaklon.notificationservice;

import com.instaklon.outbox.OutboxAutoConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * libs/outbox is on the classpath for its Kafka wire format and error handler (ADR-0006). This service produces no
 * events yet, so the outbox itself (relay, entity, table) is switched off.
 */
@SpringBootApplication(exclude = OutboxAutoConfiguration.class)
public class NotificationServiceApplication {

	public static void main(String[] args) {
		SpringApplication.run(NotificationServiceApplication.class, args);
	}

}
