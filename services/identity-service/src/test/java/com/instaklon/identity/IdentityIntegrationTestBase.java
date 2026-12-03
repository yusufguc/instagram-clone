package com.instaklon.identity;

import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * One Postgres, Kafka and Redis for the whole test run, and one Spring context for every subclass with the same
 * configuration. The containers live until the JVM exits (Ryuk removes them), so tests share one database: each must
 * make its own users and never assume it is empty.
 */
// Every test comes from one address, so the sign-in and registration limits are out of the way here
// (AuthRateLimitIntegrationTest has its own).
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
		"app.ratelimit.login-failures=1000000", "app.ratelimit.login-failures-per-ip=1000000", "app.ratelimit.register-per-ip=1000000",
		// Spans are created and propagated as in production, but nothing is sent to a collector.
		"management.tracing.export.otlp.enabled=false",
		// Actuator runs on a management port of its own in production; here a random one, so contexts never collide.
		"management.server.port=0" })
@AutoConfigureTestRestTemplate
@ActiveProfiles("test")
abstract class IdentityIntegrationTestBase {

	@ServiceConnection
	static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

	@ServiceConnection
	static final KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.0"));

	@ServiceConnection("redis")
	static final GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
			.withExposedPorts(6379);

	static {
		postgres.start();
		kafka.start();
		redis.start();
	}

}
