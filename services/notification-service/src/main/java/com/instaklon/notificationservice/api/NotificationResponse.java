package com.instaklon.notificationservice.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.instaklon.events.notification.NotificationType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/** The monolith's NotificationResponse, field for field: the frontend does not know the service moved. */
public record NotificationResponse(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long id,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) NotificationType type,
		// Absent when there is no actor (a rejected post) or no post (a new follower); omitted instead of null.
		@JsonInclude(JsonInclude.Include.NON_NULL) Long actorUserId,
		@JsonInclude(JsonInclude.Include.NON_NULL) String actorUsername,
		@JsonInclude(JsonInclude.Include.NON_NULL) Long postId,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean read,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt) {
}
