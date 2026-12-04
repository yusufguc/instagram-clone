package com.instaklon.mediaservice;

import com.nimbusds.jose.jwk.RSAKey;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.ServerSocket;

/**
 * One Postgres, one Kafka and one Garage for the whole test run; Ryuk removes them when the JVM
 * exits. The real gRPC server listens on a free port. Tests create their own keys and rows and never assume emptiness.
 */
@SpringBootTest(properties = { "app.kafka.error-handler.max-attempts=3", "app.kafka.error-handler.initial-interval=PT0.1S",
		"app.kafka.error-handler.max-interval=PT0.5S", "management.tracing.export.otlp.enabled=false", "management.server.port=0" })
abstract class ServiceTestBase {

	static final String BUCKET = GarageContainer.BUCKET;

	@ServiceConnection
	static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

	@ServiceConnection
	static final KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.0"));

	static final GarageContainer garage = new GarageContainer();

	static final int GRPC_PORT = freePort();

	// identity-service's key set, for the access tokens of the upload.
	static final RSAKey KEY = Tokens.newKey();
	static final JwksStub JWKS = new JwksStub(KEY);

	static {
		postgres.start();
		kafka.start();
		garage.start();
	}

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		// The service runs with a key that can read and write the bucket but does not own it, as it does in production
		// (ADR-0014 step 5: the upload is written here).
		registry.add("media.endpoint", garage::s3Url);
		registry.add("media.public-endpoint", garage::s3Url);
		registry.add("media.bucket", () -> BUCKET);
		registry.add("media.access-key", () -> GarageContainer.WRITE_KEY_ID);
		registry.add("media.secret-key", () -> GarageContainer.WRITE_SECRET);
		registry.add("spring.grpc.server.port", () -> GRPC_PORT);
		registry.add("media.auth.jwks-uri", JWKS::uri);
	}

	static MinioClient admin() {
		return MinioClient.builder().endpoint(garage.s3Url())
				.credentials(GarageContainer.WRITE_KEY_ID, GarageContainer.WRITE_SECRET).region("garage").build();
	}

	/** Writes straight to the bucket, the way a photo that is already there got there. */
	static void putObject(String key, byte[] content, String contentType) {
		try (ByteArrayInputStream stream = new ByteArrayInputStream(content)) {
			admin().putObject(PutObjectArgs.builder().bucket(BUCKET).object(key)
					.stream(stream, content.length, -1).contentType(contentType).build());
		}
		catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	private static int freePort() {
		try (ServerSocket socket = new ServerSocket(0)) {
			return socket.getLocalPort();
		}
		catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

}
