package com.instaklon.notificationservice;

import com.instaklon.events.notification.NotificationType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

	boolean existsByEventId(UUID eventId);

	boolean existsByTypeAndRecipientUserIdAndActorUserIdAndPostId(NotificationType type, Long recipientUserId,
			Long actorUserId, Long postId);

}
