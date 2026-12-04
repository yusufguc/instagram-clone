package com.instaklon.notificationservice;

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
 * The frontend's TypeScript types for the notification URLs are generated from this document (joined with the
 * core-service's, see frontend `gen:api`). A field not listed as required becomes optional there, forcing undefined checks on
 * data the API always sends; and a changed operation id renames the calls the screens make.
 */
@AutoConfigureMockMvc
class NotificationOpenApiTest extends ServiceTestBase {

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

	private static List<String> required(JsonNode schema) {
		List<String> required = new ArrayList<>();
		schema.path("required").forEach(node -> required.add(node.asText()));
		return required;
	}

	@Test
	void dtosTheFrontendReliesOnListTheirAlwaysPresentFieldsAsRequired() throws Exception {
		JsonNode schemas = document().path("components").path("schemas");

		assertThat(required(schemas.path("NotificationResponse"))).containsExactlyInAnyOrder("id", "type", "read", "createdAt");
		assertThat(schemas.path("NotificationResponse").path("properties").fieldNames()).toIterable()
				.containsExactlyInAnyOrder("id", "type", "actorUserId", "actorUsername", "postId", "read", "createdAt");
		assertThat(required(schemas.path("UnreadCountResponse"))).containsExactly("count");
	}

	@Test
	void theDocumentHoldsTheFourOperationsUnderTheCoreServicesOperationIds() throws Exception {
		JsonNode paths = document().path("paths");

		assertThat(paths.fieldNames()).toIterable().containsExactlyInAnyOrder("/api/notifications", "/api/notifications/unread-count",
				"/api/notifications/read-all", "/api/notifications/{id}/read");
		assertThat(paths.path("/api/notifications").path("get").path("operationId").asText()).isEqualTo("getNotifications");
		assertThat(paths.path("/api/notifications/unread-count").path("get").path("operationId").asText()).isEqualTo("unreadCount");
		assertThat(paths.path("/api/notifications/read-all").path("post").path("operationId").asText()).isEqualTo("markAllRead");
		assertThat(paths.path("/api/notifications/{id}/read").path("post").path("operationId").asText()).isEqualTo("markRead");
	}

	@Test
	void theDocumentNamesTheSameBearerSchemeAsTheCoreServiceAndNeedsNoToken() throws Exception {
		JsonNode scheme = document().path("components").path("securitySchemes").path("bearerAuth");

		assertThat(scheme.path("type").asText()).isEqualTo("http");
		assertThat(scheme.path("scheme").asText()).isEqualTo("bearer");
		assertThat(scheme.path("bearerFormat").asText()).isEqualTo("JWT");
	}

}
