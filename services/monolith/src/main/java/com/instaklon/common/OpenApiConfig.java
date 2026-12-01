package com.instaklon.common;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

	private static final String BEARER = "bearerAuth";

	// Declaring the bearer scheme is what makes Swagger UI show its Authorize button; every endpoint asks for it
	// except the sign-in ones (AuthController says so for itself).
	@Bean
	public OpenAPI instaklonOpenApi() {
		return new OpenAPI()
				.info(new Info()
						.title("InstaKlon API")
						.description("InstaKlon backend: a learning-focused social photo-sharing app")
						.version("v0"))
				.components(new Components().addSecuritySchemes(BEARER,
						new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
				.addSecurityItem(new SecurityRequirement().addList(BEARER));
	}

	/**
	 * POST /api/posts has two controller methods, one per content type, and springdoc merges them into one operation (the
	 * summary of one, the operation id and the deprecated flag of the other, depending on the order it saw them). The
	 * operation is the JSON one, named createPost as the frontend's generated client knows it; the multipart upload is
	 * deprecated (ADR-0014 step 5, removed in step 6), which is said on its own request body, not on the whole operation.
	 */
	@Bean
	public OpenApiCustomizer postCreationDocument() {
		return openApi -> {
			PathItem path = openApi.getPaths() == null ? null : openApi.getPaths().get("/api/posts");
			if (path == null || path.getPost() == null) {
				return;
			}
			Operation create = path.getPost();
			create.setOperationId("createPost");
			create.setSummary("Create a post from a photo already uploaded to media-service");
			create.setDescription("Send application/json with the mediaKey that POST /api/media returned. "
					+ "The multipart/form-data variant uploads the photo through the monolith, is deprecated and is removed "
					+ "when ADR-0014 step 6 is done.");
			create.setDeprecated(null);
			if (create.getRequestBody() != null && create.getRequestBody().getContent() != null) {
				io.swagger.v3.oas.models.media.MediaType multipart = create.getRequestBody().getContent().get("multipart/form-data");
				if (multipart != null && multipart.getSchema() != null) {
					multipart.getSchema().setDeprecated(true);
				}
			}
		};
	}

}
