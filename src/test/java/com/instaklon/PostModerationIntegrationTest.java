package com.instaklon;

import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * End-to-end check of the full post-upload pipeline: a created post
 * uploads its image to object storage (Media, see ADR overview), starts
 * PENDING, and — without any further action from the test — transitions
 * to PUBLISHED once the Kafka consumer processes it through the
 * (stubbed) NSFW checker (ADR-0003).
 *
 * Unlike Postgres/Kafka above, object storage is NOT Testcontainers
 * -managed here; this relies on the local dev Garage container
 * (./scripts/setup.sh) being up, since Spring Boot has no built-in
 * @ServiceConnection for a generic S3-compatible store.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@ActiveProfiles("test")
class PostModerationIntegrationTest {

	@Container
	@ServiceConnection
	static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

	@Container
	@ServiceConnection
	static KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.0"));

	@Container
	@ServiceConnection("redis")
	static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
			.withExposedPorts(6379);

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	PostRepository postRepository;

	@Test
	void postIsPublishedAfterAsyncModeration() throws IOException, InterruptedException {
		ResponseEntity<AuthResponse> registerResponse = restTemplate.postForEntity(
				"/api/auth/register",
				new RegisterRequest("testuser", "test@example.com", "password123"),
				AuthResponse.class);
		assertThat(registerResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		String accessToken = registerResponse.getBody().accessToken();

		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(accessToken);
		headers.setContentType(MediaType.MULTIPART_FORM_DATA);

		MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
		body.add("caption", "integration test post");
		body.add("image", new ByteArrayResource(tinyPngBytes()) {
			@Override
			public String getFilename() {
				return "test.png";
			}
		});

		ResponseEntity<PostResponse> postResponse = restTemplate.exchange(
				"/api/posts", HttpMethod.POST, new HttpEntity<>(body, headers), PostResponse.class);
		assertThat(postResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		assertThat(postResponse.getBody().status()).isEqualTo(PostStatus.PENDING);
		assertThat(postResponse.getBody().imageUrl()).isNotBlank();
		assertThat(postResponse.getBody().thumbnailUrl()).isNotBlank();

		// the presigned URL must actually serve the uploaded bytes back
		HttpResponse<byte[]> imageResponse = HttpClient.newHttpClient().send(
				HttpRequest.newBuilder(URI.create(postResponse.getBody().imageUrl())).GET().build(),
				HttpResponse.BodyHandlers.ofByteArray());
		assertThat(imageResponse.statusCode()).isEqualTo(200);

		Long postId = postResponse.getBody().id();

		await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(
				postRepository.findById(postId).orElseThrow().getStatus())
				.isEqualTo(PostStatus.PUBLISHED));
	}

	private byte[] tinyPngBytes() throws IOException {
		BufferedImage image = new BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(image, "png", out);
		return out.toByteArray();
	}

}
