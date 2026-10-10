package com.instaklon.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;

public record AuthResponse(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String accessToken,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long userId,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String username) {
}
