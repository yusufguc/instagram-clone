package com.instaklon.notification;

import com.instaklon.notification.event.NotificationEvent;
import com.instaklon.outbox.OutboxPublisher;
import org.springframework.stereotype.Component;

/**
 * Used by Follow/Engagement/Moderation to fire a notification without
 * depending on how notifications are stored or delivered — they just
 * publish an event, same pattern as PostUploadedEvent (ADR-0003).
 */
@Component
public class NotificationPublisher {

	public static final String NOTIFICATIONS_TOPIC = "notifications";

	private final OutboxPublisher outbox;

	public NotificationPublisher(OutboxPublisher outbox) {
		this.outbox = outbox;
	}

	public void publish(NotificationEvent event) {
		outbox.publish(NOTIFICATIONS_TOPIC, event.recipientUserId().toString(), event);
	}

}
