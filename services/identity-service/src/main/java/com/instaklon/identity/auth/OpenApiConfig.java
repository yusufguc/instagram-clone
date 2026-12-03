package com.instaklon.identity.auth;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** This service's API document, served at /v3/api-docs; the gateway publishes it at /v3/api-docs/identity. */
@Configuration
public class OpenApiConfig {

	private static final String BEARER = "bearerAuth";

	// The same bearer scheme name the other documents declare (the joined document needs one definition); the auth
	// endpoints themselves ask for no token (AuthController).
	@Bean
	public OpenAPI identityOpenApi() {
		return new OpenAPI()
				.info(new Info()
						.title("InstaKlon identity-service API")
						.description("Accounts and sessions: register, login, refresh, logout (ADR-0017)")
						.version("v0"))
				.components(new Components().addSecuritySchemes(BEARER,
						new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
				.addSecurityItem(new SecurityRequirement().addList(BEARER));
	}

}
