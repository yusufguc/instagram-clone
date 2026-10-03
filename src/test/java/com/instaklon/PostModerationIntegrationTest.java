package com.instaklon;

import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import com.instaklon.post.dto.CreatePostRequest;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * End-to-end check of the async moderation pipeline (ADR-0003): a created
 * post starts PENDING and, without any further action from the test,
 * transitions to PUBLISHED once the Kafka consumer processes it through
 * the (stubbed) NSFW checker.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class PostModerationIntegrationTest {

	@Container
	@ServiceConnection
	static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

	@Container
	@ServiceConnection
	static KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.0"));

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	PostRepository postRepository;

	@Test
	void postIsPublishedAfterAsyncModeration() {
		ResponseEntity<AuthResponse> registerResponse = restTemplate.postForEntity(
				"/api/auth/register",
				new RegisterRequest("testuser", "test@example.com", "password123"),
				AuthResponse.class);
		assertThat(registerResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		String accessToken = registerResponse.getBody().accessToken();

		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(accessToken);
		HttpEntity<CreatePostRequest> postRequest =
				new HttpEntity<>(new CreatePostRequest("integration test post"), headers);

		ResponseEntity<PostResponse> postResponse = restTemplate.exchange(
				"/api/posts", HttpMethod.POST, postRequest, PostResponse.class);
		assertThat(postResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		assertThat(postResponse.getBody().status()).isEqualTo(PostStatus.PENDING);

		Long postId = postResponse.getBody().id();

		await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(
				postRepository.findById(postId).orElseThrow().getStatus())
				.isEqualTo(PostStatus.PUBLISHED));
	}

}
