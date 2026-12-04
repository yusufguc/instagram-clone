package com.instaklon.notificationservice;

import com.instaklon.events.Topics;
import com.instaklon.events.notification.NotificationImportedEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Instant;

/**
 * Step 3 of ADR-0013: takes in the notifications core-service had already stored. The archive is copied exactly as it
 * is: the rule that skips a second LIKE for the same actor and post belongs to new events (NotificationConsumer), not to
 * rows that already exist in core-service.
 *
 * One statement per event. A row with that event id already here (the shadow stored it from the {@code notifications}
 * topic, but marking read only ever wrote to core-service's table) gets the imported created_at and is read if either side
 * says so; any other event id is inserted. Read is "either side", not "the imported value": once the reads moved here, a
 * copy that is run again carries core-service's stale flags and must not mark anything unread. A repeated import changes
 * nothing. The conflict target is the partial unique index of V1
 * ({@code event_id IS NOT NULL}); Postgres matches a partial index when the statement repeats its predicate.
 */
@Component
public class NotificationImportConsumer {

	private final JdbcTemplate jdbc;

	public NotificationImportConsumer(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	@KafkaListener(topics = Topics.NOTIFICATION_IMPORTS, groupId = "notification-service")
	public void onNotificationImported(NotificationImportedEvent event) {
		jdbc.update("INSERT INTO notifications (recipient_user_id, type, actor_user_id, post_id, read, created_at, event_id)"
				+ " VALUES (?, ?, ?, ?, ?, ?, ?)"
				+ " ON CONFLICT (event_id) WHERE event_id IS NOT NULL"
				+ " DO UPDATE SET read = notifications.read OR EXCLUDED.read, created_at = EXCLUDED.created_at",
				event.recipientUserId(), event.type().name(), event.actorUserId(), event.postId(), event.read(),
				Timestamp.from(Instant.ofEpochMilli(event.createdAtMillis())), event.eventId());
	}

}
