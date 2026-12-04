package com.instaklon;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The frontend's TypeScript types are generated from this document, and a field
 * not listed as required becomes optional there, forcing undefined checks on data
 * the API always sends. Guards the DTOs the screens depend on.
 */
class OpenApiContractIntegrationTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	private static final Map<String, List<String>> REQUIRED_FIELDS = Map.ofEntries(
			Map.entry("UserResponse", List.of("id", "username", "email", "privateAccount", "role", "createdAt")),
			Map.entry("FollowListEntryResponse", List.of("id", "username", "privateAccount", "createdAt", "followId")),
			Map.entry("LikeResponse", List.of("liked", "likeCount")),
			Map.entry("UserSummaryResponse", List.of("id", "username", "privateAccount", "createdAt")),
			Map.entry("CommentResponse", List.of("id", "postId", "userId", "authorUsername", "body", "createdAt")),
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

	// Swagger UI shows its Authorize button only when the document declares a bearer scheme, and without it the
	// protected endpoints cannot be tried from the page. 
	@Test
	void swaggerOffersABearerTokenForProtectedEndpoints() throws Exception {
		JsonNode document = new ObjectMapper().readTree(restTemplate.getForObject("/v3/api-docs", String.class));

		JsonNode scheme = document.path("components").path("securitySchemes").path("bearerAuth");
		assertThat(scheme.path("type").asText()).isEqualTo("http");
		assertThat(scheme.path("scheme").asText()).isEqualTo("bearer");
		assertThat(scheme.path("bearerFormat").asText()).isEqualTo("JWT");

		List<String> required = new ArrayList<>();
		document.path("security").forEach(requirement -> requirement.fieldNames().forEachRemaining(required::add));
		assertThat(required).as("required for every endpoint unless an endpoint says otherwise").contains("bearerAuth");

		assertThat(document.path("paths").path("/api/posts/{id}").path("get").has("security"))
				.as("a protected endpoint inherits the document's requirement").isFalse();
	}

	// ADR-0017 step 5: signing in is identity-service's, and its document is the one that lists the four auth operations.
	@Test
	void theDocumentHasNoAuthPathsAndNoSignInSchemas() throws Exception {
		JsonNode document = new ObjectMapper().readTree(restTemplate.getForObject("/v3/api-docs", String.class));

		document.path("paths").fieldNames().forEachRemaining(path -> assertThat(path).as("a path of the document").doesNotStartWith("/api/auth"));
		assertThat(document.path("paths").has("/.well-known/jwks.json")).isFalse();
		for (String schema : List.of("AuthResponse", "LoginRequest", "RegisterRequest")) {
			assertThat(document.path("components").path("schemas").has(schema)).as(schema).isFalse();
		}
	}

	// ADR-0014 steps 5 and 6: POST /api/posts takes JSON (a media key) and nothing else.
	@Test
	void postsAreCreatedFromAMediaKeyAndThereIsNoMultipartVariant() throws Exception {
		JsonNode document = new ObjectMapper().readTree(restTemplate.getForObject("/v3/api-docs", String.class));

		JsonNode operation = document.path("paths").path("/api/posts").path("post");
		assertThat(operation.path("operationId").asText()).isEqualTo("createPost");
		assertThat(operation.path("deprecated").asBoolean()).isFalse();
		JsonNode content = operation.path("requestBody").path("content");
		assertThat(content.has("application/json")).isTrue();
		assertThat(content.has("multipart/form-data")).isFalse();
		JsonNode request = document.path("components").path("schemas").path("CreatePostRequest");
		List<String> required = new ArrayList<>();
		request.path("required").forEach(node -> required.add(node.asText()));
		assertThat(required).containsExactlyInAnyOrder("mediaKey", "caption");
	}

}
