package com.instaklon.notification;

import com.instaklon.events.notification.NotificationType;
import com.instaklon.events.Topics;
import com.instaklon.events.notification.NotificationEvent;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class NotificationConsumer {

	private final NotificationRepository notificationRepository;

	public NotificationConsumer(NotificationRepository notificationRepository) {
		this.notificationRepository = notificationRepository;
	}

	// Delivery is at-least-once, so the same event can arrive twice; it must still notify once.
	@KafkaListener(topics = Topics.NOTIFICATIONS)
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
		Notification notification = Notification.builder()
				.recipientUserId(event.recipientUserId())
				.type(event.type())
				.actorUserId(event.actorUserId())
				.postId(event.postId())
				.eventId(event.eventId())
				.read(false)
				.build();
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
