package com.instaklon.follow.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

public record FollowRequestResponse(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long id,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long followerId,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String followerUsername,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt) {
}
