package com.instaklon.moderationservice;

import com.nimbusds.jose.jwk.RSAKey;
import com.instaklon.moderationservice.storage.GrpcMediaStorage;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * One Postgres and one Kafka for the whole test run (Ryuk removes them when the JVM exits), the real consumer, outbox
 * and error handler, and stand-ins only for the model and for media-service ({@link TestBeans}).
 */
// A short back-off and three attempts, so a failing message reaches the dead-letter topic in a moment, not in seconds.
@SpringBootTest(properties = { "app.kafka.error-handler.max-attempts=3", "app.kafka.error-handler.initial-interval=PT0.1S",
		"app.kafka.error-handler.max-interval=PT0.5S",
		// Spans are created and propagated as in production, but nothing is sent to a collector.
		"management.tracing.export.otlp.enabled=false",
		// Deadlines and the retry wait short enough for tests that make media-service slow or fail (the defaults are 2 s,
		// 300 ms and 100 ms).
		"moderation.media.download-timeout=PT0.5S", "moderation.media.signed-urls-timeout=PT1S",
		"moderation.media.download-retry-wait=PT0.01S" })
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

	// media-service is a real gRPC server on a free port, and the real client in the service talks to it.
	static final int MEDIA_PORT;

	static {
		postgres.start();
		kafka.start();
		try {
			MEDIA_PORT = TestBeans.STORAGE.start();
		}
		catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	@DynamicPropertySource
	static void media(DynamicPropertyRegistry registry) {
		registry.add("moderation.media.grpc-target", () -> "127.0.0.1:" + MEDIA_PORT);
	}

	@Autowired
	GrpcMediaStorage mediaClient;

	@AfterEach
	void resetMedia() {
		TestBeans.STORAGE.reset();
		mediaClient.downloadBreaker().reset();
		mediaClient.signedUrlsBreaker().reset();
	}

}
