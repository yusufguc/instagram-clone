package com.instaklon.moderationservice;

import com.nimbusds.jose.jwk.RSAKey;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * One Postgres and one Kafka for the whole test run (Ryuk removes them when the JVM exits), the real consumer, outbox
 * and error handler, and stand-ins only for the model and for object storage ({@link TestBeans}).
 */
// A short back-off and three attempts, so a failing message reaches the dead-letter topic in a moment, not in seconds.
@SpringBootTest(properties = { "app.kafka.error-handler.max-attempts=3", "app.kafka.error-handler.initial-interval=PT0.1S",
		"app.kafka.error-handler.max-interval=PT0.5S",
		// Spans are created and propagated as in production, but nothing is sent to a collector.
		"management.tracing.export.otlp.enabled=false" })
@ActiveProfiles("test")
@Import(TestBeans.class)
abstract class ServiceTestBase {

	@ServiceConnection
	static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

	@ServiceConnection
	static final KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.0"));

	static final RSAKey KEY = Tokens.newKey();
	static final JwksStub JWKS = new JwksStub(KEY);

	// Called by the subclasses that need the shared key set (a property a subclass registers does not override one
	// registered here, so it is opt-in).
	static void sharedJwks(DynamicPropertyRegistry registry) {
		registry.add("moderation.auth.jwks-uri", JWKS::uri);
	}

	static {
		postgres.start();
		kafka.start();
	}

}
