package com.instaklon.identity.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The body of register, login and refresh: three fields, the same as when the monolith (now core-service) served the auth API (the refresh token travels in the cookie). Always
 * present, which the API document says so that the generated types do not make them optional.
 */
public record AuthResponse(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String accessToken,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long userId,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String username) {
}
