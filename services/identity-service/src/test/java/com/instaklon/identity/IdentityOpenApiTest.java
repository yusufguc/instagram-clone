package com.instaklon.identity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The frontend's TypeScript types for the auth URLs are generated from this document (joined with the other services', see
 * frontend `gen:api`). The generator strips the monolith's own /api/auth paths and takes these, so the operation ids and the
 * required fields must stay what the monolith's were: a changed operation id renames the calls the screens make, and a field
 * not listed as required becomes optional there.
 */
class IdentityOpenApiTest extends IdentityIntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	private JsonNode document() throws Exception {
		// No token: the type generator fetches the document the way it fetches the others.
		ResponseEntity<String> response = restTemplate.getForEntity("/v3/api-docs", String.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
		return new ObjectMapper().readTree(response.getBody());
	}

	private static List<String> required(JsonNode schema) {
		List<String> required = new ArrayList<>();
		schema.path("required").forEach(node -> required.add(node.asText()));
		return required;
	}

	@Test
	void theDocumentHoldsTheFourAuthOperationsUnderTheMonolithsOperationIds() throws Exception {
		JsonNode paths = document().path("paths");

		assertThat(paths.fieldNames()).toIterable().containsExactlyInAnyOrder("/api/auth/register", "/api/auth/login",
				"/api/auth/refresh", "/api/auth/logout");
		assertThat(paths.path("/api/auth/register").path("post").path("operationId").asText()).isEqualTo("register");
		assertThat(paths.path("/api/auth/login").path("post").path("operationId").asText()).isEqualTo("login");
		assertThat(paths.path("/api/auth/refresh").path("post").path("operationId").asText()).isEqualTo("refresh");
		assertThat(paths.path("/api/auth/logout").path("post").path("operationId").asText()).isEqualTo("logout");
	}

	@Test
	void theAuthResponseListsItsThreeFieldsAsRequiredAndNoOperationAsksForAToken() throws Exception {
		JsonNode document = document();

		assertThat(required(document.path("components").path("schemas").path("AuthResponse")))
				.containsExactlyInAnyOrder("accessToken", "userId", "username");
		for (String path : List.of("register", "login", "refresh", "logout")) {
			JsonNode security = document.path("paths").path("/api/auth/" + path).path("post").path("security");
			assertThat(security.isArray() && security.isEmpty()).as(path + " asks for no bearer token").isTrue();
		}
		assertThat(document.path("components").path("securitySchemes").path("bearerAuth").path("scheme").asText()).isEqualTo("bearer");
	}

}
