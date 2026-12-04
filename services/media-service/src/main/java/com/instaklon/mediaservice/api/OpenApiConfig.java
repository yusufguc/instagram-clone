package com.instaklon.mediaservice.api;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** This service's API document, served at /v3/api-docs; the gateway publishes it at /v3/api-docs/media. */
@Configuration
public class OpenApiConfig {

	private static final String BEARER = "bearerAuth";

	// The same bearer scheme core-service declares: the tokens are identity-service's.
	@Bean
	public OpenAPI mediaOpenApi() {
		return new OpenAPI()
				.info(new Info()
						.title("InstaKlon media-service API")
						.description("Photo upload (ADR-0014)")
						.version("v0"))
				.components(new Components().addSecuritySchemes(BEARER,
						new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
				.addSecurityItem(new SecurityRequirement().addList(BEARER));
	}

}
