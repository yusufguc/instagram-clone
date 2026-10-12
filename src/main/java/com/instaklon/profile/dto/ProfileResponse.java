package com.instaklon.profile.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

public record ProfileResponse(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long id,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String username,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean privateAccount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,
		// Published posts (all of them for the owner); the number is public even when the photos are not.
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long postCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long followerCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long followingCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Relationship relationship,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean canViewPosts) {
}
