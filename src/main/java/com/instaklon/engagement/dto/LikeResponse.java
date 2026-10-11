package com.instaklon.engagement.dto;

import io.swagger.v3.oas.annotations.media.Schema;

public record LikeResponse(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean liked,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long likeCount) {
}
