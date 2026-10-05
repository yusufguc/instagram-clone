package com.instaklon.notification.event;

import com.instaklon.notification.NotificationType;

/**
 * actorUserId and postId are nullable depending on type — a POST_REJECTED
 * notification has no human actor (the moderation worker triggered it).
 */
public record NotificationEvent(NotificationType type, Long recipientUserId, Long actorUserId, Long postId) {
}
