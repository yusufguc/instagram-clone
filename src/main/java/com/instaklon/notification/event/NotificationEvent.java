package com.instaklon.notification.event;

import com.instaklon.notification.NotificationType;

import java.util.UUID;

/**
 * actorUserId and postId are nullable depending on type — a POST_REJECTED
 * notification has no human actor (the moderation worker triggered it).
 * eventId is fixed when the event is created, so a redelivered message (the
 * relay sent it twice, the consumer re-read it) is recognisable; it is null
 * only on messages that were already in the topic before it existed.
 */
public record NotificationEvent(NotificationType type, Long recipientUserId, Long actorUserId, Long postId,
		UUID eventId) {

	public NotificationEvent(NotificationType type, Long recipientUserId, Long actorUserId, Long postId) {
		this(type, recipientUserId, actorUserId, postId, UUID.randomUUID());
	}

}
