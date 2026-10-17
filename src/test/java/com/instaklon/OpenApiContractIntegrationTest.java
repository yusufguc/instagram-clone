package com.instaklon;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The frontend's TypeScript types are generated from this document, and a field
 * not listed as required becomes optional there, forcing undefined checks on data
 * the API always sends. Guards the DTOs the screens depend on.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@ActiveProfiles("test")
class OpenApiContractIntegrationTest {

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

	private static final Map<String, List<String>> REQUIRED_FIELDS = Map.ofEntries(
			Map.entry("AuthResponse", List.of("accessToken", "userId", "username")),
			Map.entry("UserResponse", List.of("id", "username", "email", "privateAccount", "role", "createdAt")),
			Map.entry("FlaggedCountResponse", List.of("count")),
			Map.entry("FollowListEntryResponse", List.of("id", "username", "privateAccount", "createdAt", "followId")),
			Map.entry("LikeResponse", List.of("liked", "likeCount")),
			Map.entry("UserSummaryResponse", List.of("id", "username", "privateAccount", "createdAt")),
			Map.entry("CommentResponse", List.of("id", "postId", "userId", "authorUsername", "body", "createdAt")),
			Map.entry("NotificationResponse", List.of("id", "type", "read", "createdAt")),
			Map.entry("UnreadCountResponse", List.of("count")),
			Map.entry("PendingCountResponse", List.of("count")),
			Map.entry("FollowRequestResponse", List.of("id", "followerId", "followerUsername", "createdAt")),
			Map.entry("FollowResponse", List.of("id", "followerId", "followeeId", "status")),
			Map.entry("ProfileResponse", List.of("id", "username", "privateAccount", "createdAt", "postCount", "followerCount",
					"followingCount", "relationship", "canViewPosts")),
			Map.entry("PostResponse", List.of("id", "userId", "authorUsername", "caption", "status", "likeCount", "likedByMe",
					"commentCount", "createdAt")));

	@Test
	void dtosTheFrontendReliesOnListTheirAlwaysPresentFieldsAsRequired() throws Exception {
		String document = restTemplate.getForObject("/v3/api-docs", String.class);
		JsonNode schemas = new ObjectMapper().readTree(document).path("components").path("schemas");

		REQUIRED_FIELDS.forEach((schema, expected) -> {
			List<String> required = new ArrayList<>();
			schemas.path(schema).path("required").forEach(node -> required.add(node.asText()));
			assertThat(required).as("required fields of " + schema).containsExactlyInAnyOrderElementsOf(expected);
		});
	}

	@Test
	void postImageUrlsStayOptionalBecausePostsWithoutImagesOmitThem() throws Exception {
		String document = restTemplate.getForObject("/v3/api-docs", String.class);
		JsonNode post = new ObjectMapper().readTree(document).path("components").path("schemas").path("PostResponse");

		List<String> required = new ArrayList<>();
		post.path("required").forEach(node -> required.add(node.asText()));
		assertThat(post.path("properties").has("imageUrl")).isTrue();
		assertThat(required).doesNotContain("imageUrl", "thumbnailUrl");
	}

}
