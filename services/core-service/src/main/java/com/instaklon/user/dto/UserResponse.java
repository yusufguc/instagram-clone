package com.instaklon.user.dto;

import com.instaklon.user.Role;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

public record UserResponse(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long id,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String username,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String email,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean privateAccount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Role role,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt) {
}
