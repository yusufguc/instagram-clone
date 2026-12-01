package com.instaklon.mediaservice;

import com.instaklon.outbox.OutboxAutoConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * libs/outbox is on the classpath for its Kafka wire format and error handler (ADR-0006). This service produces no
 * events, so the outbox itself (relay, entity, table) is switched off, as in notification-service.
 */
@SpringBootApplication(exclude = OutboxAutoConfiguration.class, excludeName = {
		// Spring Security on the classpath (the upload checks tokens, ADR-0014 step 5) would make Spring gRPC demand
		// credentials on port 9085 too. gRPC stays as it was: internal network only, no authentication (ADR-0014).
		"org.springframework.boot.grpc.server.autoconfigure.security.GrpcServerSecurityAutoConfiguration",
		"org.springframework.boot.grpc.server.autoconfigure.security.GrpcServerOAuth2ResourceServerAutoConfiguration" })
public class MediaServiceApplication {

	public static void main(String[] args) {
		SpringApplication.run(MediaServiceApplication.class, args);
	}

}
