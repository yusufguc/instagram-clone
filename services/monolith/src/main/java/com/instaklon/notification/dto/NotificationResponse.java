package com.instaklon.notification.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.instaklon.events.notification.NotificationType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

public record NotificationResponse(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long id,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) NotificationType type,
		// Absent when there is no actor (a rejected post) or no post (a new follower); omitted instead of null
		// so the generated optional TypeScript type says the same thing.
		@JsonInclude(JsonInclude.Include.NON_NULL) Long actorUserId,
		@JsonInclude(JsonInclude.Include.NON_NULL) String actorUsername,
		@JsonInclude(JsonInclude.Include.NON_NULL) Long postId,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean read,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt) {
}
