package com.instaklon.common;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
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

}
