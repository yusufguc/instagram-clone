package com.instaklon.post.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.instaklon.post.PostStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

public record PostResponse(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long id,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long userId,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String authorUsername,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String caption,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) PostStatus status,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long likeCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean likedByMe,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long commentCount,
		// Left out of the JSON (not sent as null) when a post has no image, which is what the
		// optional TypeScript type says; @Schema(nullable) has no effect in this OpenAPI version.
		@JsonInclude(JsonInclude.Include.NON_NULL) String imageUrl,
		@JsonInclude(JsonInclude.Include.NON_NULL) String thumbnailUrl,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt) {
}
