package com.instaklon.notification.dto;

import com.instaklon.notification.NotificationType;

import java.time.Instant;

public record NotificationResponse(Long id, NotificationType type, Long actorUserId, String actorUsername,
		Long postId, boolean read, Instant createdAt) {
}
