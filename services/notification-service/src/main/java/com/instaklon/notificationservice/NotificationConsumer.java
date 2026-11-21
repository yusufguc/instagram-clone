package com.instaklon.notificationservice;

import com.instaklon.events.Topics;
import com.instaklon.events.notification.NotificationEvent;
import com.instaklon.events.notification.NotificationType;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Stores every notification event of the notifications topic in this service's own table (ADR-0013): deduplicated by
 * event id, one LIKE per recipient, actor and post. Since step 4 this is the only consumer of the topic; the monolith's
 * own consumer, whose rules these are, is gone.
 */
@Component
public class NotificationConsumer {

	private final NotificationRepository notificationRepository;

	public NotificationConsumer(NotificationRepository notificationRepository) {
		this.notificationRepository = notificationRepository;
	}

	// Delivery is at-least-once, so the same event can arrive twice; it must still be stored once.
	@KafkaListener(topics = Topics.NOTIFICATIONS, groupId = "notification-service")
	public void onNotificationEvent(NotificationEvent event) {
		if (event.eventId() != null && notificationRepository.existsByEventId(event.eventId())) {
			return;
		}
		// Like, unlike, like again is one reason to be told, not two (several events, not a redelivery).
		if (event.type() == NotificationType.LIKE && notificationRepository
				.existsByTypeAndRecipientUserIdAndActorUserIdAndPostId(event.type(), event.recipientUserId(),
						event.actorUserId(), event.postId())) {
			return;
		}
		Notification notification = new Notification(event.recipientUserId(), event.type(), event.actorUserId(),
				event.postId(), event.eventId());
		try {
			notificationRepository.save(notification);
		}
		catch (DataIntegrityViolationException e) {
			// The same event was stored by someone else between the check and the insert.
			if (event.eventId() == null || !notificationRepository.existsByEventId(event.eventId())) {
				throw e;
			}
		}
	}

}
