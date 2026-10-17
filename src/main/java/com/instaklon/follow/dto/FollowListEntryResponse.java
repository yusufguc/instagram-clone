package com.instaklon.follow.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/** One row of a follower/following list: the user, plus the id of the follow, which is the list's paging cursor. */
public record FollowListEntryResponse(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long id,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String username,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean privateAccount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long followId) {
}
