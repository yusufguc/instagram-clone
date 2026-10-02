package com.instaklon;

import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import com.instaklon.post.dto.CreatePostRequest;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.user.dto.CreateUserRequest;
import com.instaklon.user.dto.UserResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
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
		ResponseEntity<UserResponse> userResponse = restTemplate.postForEntity(
				"/api/users", new CreateUserRequest("testuser", "test@example.com"), UserResponse.class);
		assertThat(userResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		Long userId = userResponse.getBody().id();

		ResponseEntity<PostResponse> postResponse = restTemplate.postForEntity(
				"/api/posts", new CreatePostRequest(userId, "integration test post"), PostResponse.class);
		assertThat(postResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		assertThat(postResponse.getBody().status()).isEqualTo(PostStatus.PENDING);

		Long postId = postResponse.getBody().id();

		await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(
				postRepository.findById(postId).orElseThrow().getStatus())
				.isEqualTo(PostStatus.PUBLISHED));
	}

}
