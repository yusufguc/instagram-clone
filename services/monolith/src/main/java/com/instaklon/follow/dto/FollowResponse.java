package com.instaklon.follow.dto;

import com.instaklon.follow.FollowStatus;
import io.swagger.v3.oas.annotations.media.Schema;

public record FollowResponse(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long id,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long followerId,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long followeeId,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) FollowStatus status) {
}
