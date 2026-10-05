package com.instaklon.notification;

import com.instaklon.notification.event.NotificationEvent;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Used by Follow/Engagement/Moderation to fire a notification without
 * depending on how notifications are stored or delivered — they just
 * publish an event, same pattern as PostUploadedEvent (ADR-0003).
 */
@Component
public class NotificationPublisher {

	public static final String NOTIFICATIONS_TOPIC = "notifications";

	private final KafkaTemplate<String, Object> kafkaTemplate;

	public NotificationPublisher(KafkaTemplate<String, Object> kafkaTemplate) {
		this.kafkaTemplate = kafkaTemplate;
	}

	public void publish(NotificationEvent event) {
		kafkaTemplate.send(NOTIFICATIONS_TOPIC, event.recipientUserId().toString(), event);
	}

}
