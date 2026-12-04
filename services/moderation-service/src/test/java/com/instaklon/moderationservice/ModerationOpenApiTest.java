package com.instaklon.moderationservice;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * The frontend's TypeScript types for the admin review URLs are generated from this document, joined with core-service's
 * and notification-service's (frontend `gen:api`). A field not listed as required becomes optional there; a changed
 * operation id renames a generated name; and PostResponse must stay identical to core-service's, or the join stops.
 */
@AutoConfigureMockMvc
class ModerationOpenApiTest extends ServiceTestBase {

	@DynamicPropertySource
	static void keys(DynamicPropertyRegistry registry) {
		sharedJwks(registry);
	}

	@Autowired
	MockMvc mvc;

	private JsonNode document() throws Exception {
		// No token: the type generator fetches the document the way it fetches core-service's.
		return new ObjectMapper().readTree(mvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString());
	}

	private static List<String> list(JsonNode array) {
		List<String> out = new ArrayList<>();
		array.forEach(node -> out.add(node.asText()));
		return out;
	}

	@Test
	void theReviewItemIsPublishedAsTheCoreServicesPostResponse() throws Exception {
		JsonNode schemas = document().path("components").path("schemas");

		assertThat(schemas.fieldNames()).toIterable().containsExactlyInAnyOrder("PostResponse", "FlaggedCountResponse");
		JsonNode post = schemas.path("PostResponse");
		assertThat(list(post.path("required"))).containsExactlyInAnyOrder("id", "userId", "authorUsername", "caption", "status",
				"likeCount", "likedByMe", "commentCount", "createdAt");
		assertThat(post.path("properties").fieldNames()).toIterable().containsExactlyInAnyOrder("id", "userId", "authorUsername",
				"caption", "status", "likeCount", "likedByMe", "commentCount", "imageUrl", "thumbnailUrl", "createdAt");
		assertThat(list(post.path("properties").path("status").path("enum"))).containsExactly("PENDING", "PUBLISHED", "FLAGGED", "REJECTED");
		assertThat(list(schemas.path("FlaggedCountResponse").path("required"))).containsExactly("count");
	}

	@Test
	void theDocumentHoldsTheSixAdminOperationsUnderTheNamesTheFrontendTypesUse() throws Exception {
		JsonNode paths = document().path("paths");

		assertThat(paths.fieldNames()).toIterable().containsExactlyInAnyOrder("/api/admin/moderation/flagged",
				"/api/admin/moderation/flagged/count", "/api/admin/moderation/rejected", "/api/admin/moderation/posts/{id}/approve",
				"/api/admin/moderation/posts/{id}/reject", "/api/admin/moderation/posts/{id}/restore");
		assertThat(paths.path("/api/admin/moderation/flagged").path("get").path("operationId").asText()).isEqualTo("flagged");
		assertThat(paths.path("/api/admin/moderation/rejected").path("get").path("operationId").asText()).isEqualTo("rejected");
		assertThat(paths.path("/api/admin/moderation/flagged/count").path("get").path("operationId").asText()).isEqualTo("count");
		assertThat(paths.path("/api/admin/moderation/posts/{id}/approve").path("post").path("operationId").asText()).isEqualTo("approve_1");
		assertThat(paths.path("/api/admin/moderation/posts/{id}/reject").path("post").path("operationId").asText()).isEqualTo("reject_1");
		assertThat(paths.path("/api/admin/moderation/posts/{id}/restore").path("post").path("operationId").asText()).isEqualTo("restore");
	}

	@Test
	void theDocumentNamesTheSameBearerSchemeAsTheCoreServiceAndNeedsNoToken() throws Exception {
		JsonNode scheme = document().path("components").path("securitySchemes").path("bearerAuth");

		assertThat(scheme.path("type").asText()).isEqualTo("http");
		assertThat(scheme.path("scheme").asText()).isEqualTo("bearer");
		assertThat(scheme.path("bearerFormat").asText()).isEqualTo("JWT");
	}

}
