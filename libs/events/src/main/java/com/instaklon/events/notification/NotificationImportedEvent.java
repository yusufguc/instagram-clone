package com.instaklon.events.notification;

import java.util.UUID;

/**
 * One notification the monolith had already stored, copied to notification-service once (ADR-0013, step 3). Unlike
 * {@link NotificationEvent} it carries what the monolith's row knows and the event does not: whether it was read and
 * when it was created. {@code eventId} is never null: it is the row's own event id, or, for a row from before event ids
 * existed, an id derived from the row id, so copying the same row twice names it the same way. Time is epoch
 * milliseconds, as in the other events, because the outbox's JSON writer cannot write an {@code Instant}.
 */
public record NotificationImportedEvent(UUID eventId, Long recipientUserId, NotificationType type, Long actorUserId,
		Long postId, boolean read, long createdAtMillis) {
}
