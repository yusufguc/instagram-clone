package com.instaklon.post.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A post made from a photo that was already uploaded to media-service (ADR-0014 step 5): the key it returned, and the
 * caption. core-service checks with media-service that the caller uploaded that key.
 */
public record CreatePostRequest(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The mediaKey that POST /api/media returned") String mediaKey,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String caption) {
}
