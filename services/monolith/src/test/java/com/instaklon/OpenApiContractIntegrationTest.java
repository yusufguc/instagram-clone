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
			Map.entry("AuthResponse", List.of("accessToken", "userId", "username")),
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
	// protected endpoints cannot be tried from the page. The sign-in endpoints take no bearer token.
	@Test
	void swaggerOffersABearerTokenForProtectedEndpointsButNotForSigningIn() throws Exception {
		JsonNode document = new ObjectMapper().readTree(restTemplate.getForObject("/v3/api-docs", String.class));

		JsonNode scheme = document.path("components").path("securitySchemes").path("bearerAuth");
		assertThat(scheme.path("type").asText()).isEqualTo("http");
		assertThat(scheme.path("scheme").asText()).isEqualTo("bearer");
		assertThat(scheme.path("bearerFormat").asText()).isEqualTo("JWT");

		List<String> required = new ArrayList<>();
		document.path("security").forEach(requirement -> requirement.fieldNames().forEachRemaining(required::add));
		assertThat(required).as("required for every endpoint unless an endpoint says otherwise").contains("bearerAuth");

		for (String signIn : List.of("/api/auth/login", "/api/auth/register", "/api/auth/refresh", "/api/auth/logout")) {
			JsonNode operation = document.path("paths").path(signIn).path("post");
			assertThat(operation.has("security")).as(signIn + " states its own requirements").isTrue();
			assertThat(operation.path("security").size()).as(signIn + " needs no bearer token").isZero();
		}
		assertThat(document.path("paths").path("/api/posts/{id}").path("get").has("security"))
				.as("a protected endpoint inherits the document's requirement").isFalse();
	}

	// Step 5 of ADR-0014: POST /api/posts takes JSON (a media key) and, until step 6, still the multipart upload.
	@Test
	void postsCanBeCreatedFromAMediaKeyAndTheMultipartUploadIsMarkedDeprecated() throws Exception {
		JsonNode document = new ObjectMapper().readTree(restTemplate.getForObject("/v3/api-docs", String.class));

		JsonNode operation = document.path("paths").path("/api/posts").path("post");
		assertThat(operation.path("operationId").asText()).isEqualTo("createPost");
		assertThat(operation.path("deprecated").asBoolean()).as("the JSON way is the current one").isFalse();
		JsonNode content = operation.path("requestBody").path("content");
		assertThat(content.has("application/json")).isTrue();
		assertThat(content.path("multipart/form-data").path("schema").path("deprecated").asBoolean()).isTrue();
		assertThat(content.path("application/json").path("schema").path("deprecated").asBoolean()).isFalse();
		JsonNode request = document.path("components").path("schemas").path("CreatePostRequest");
		List<String> required = new ArrayList<>();
		request.path("required").forEach(node -> required.add(node.asText()));
		assertThat(required).containsExactlyInAnyOrder("mediaKey", "caption");
	}

}
