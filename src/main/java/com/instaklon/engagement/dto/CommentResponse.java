package com.instaklon.engagement.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

public record CommentResponse(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long id,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long postId,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long userId,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String authorUsername,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String body,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt) {
}
