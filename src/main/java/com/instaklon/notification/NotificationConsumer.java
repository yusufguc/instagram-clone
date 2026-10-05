package com.instaklon.notification;

import com.instaklon.notification.event.NotificationEvent;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class NotificationConsumer {

	private final NotificationRepository notificationRepository;

	public NotificationConsumer(NotificationRepository notificationRepository) {
		this.notificationRepository = notificationRepository;
	}

	@KafkaListener(topics = NotificationPublisher.NOTIFICATIONS_TOPIC)
	public void onNotificationEvent(NotificationEvent event) {
		Notification notification = Notification.builder()
				.recipientUserId(event.recipientUserId())
				.type(event.type())
				.actorUserId(event.actorUserId())
				.postId(event.postId())
				.read(false)
				.build();
		notificationRepository.save(notification);
	}

}
