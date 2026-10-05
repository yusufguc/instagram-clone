package com.instaklon.notification;

import com.instaklon.common.ForbiddenException;
import com.instaklon.common.NotFoundException;
import com.instaklon.notification.dto.NotificationResponse;
import com.instaklon.user.User;
import com.instaklon.user.UserRepository;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class NotificationService {

	private final NotificationRepository notificationRepository;
	private final UserRepository userRepository;

	public NotificationService(NotificationRepository notificationRepository, UserRepository userRepository) {
		this.notificationRepository = notificationRepository;
		this.userRepository = userRepository;
	}

	public List<NotificationResponse> getNotifications(Long userId) {
		return notificationRepository.findByRecipientUserIdOrderByCreatedAtDesc(userId).stream()
				.map(this::toResponse)
				.toList();
	}

	public void markRead(Long notificationId, Long userId) {
		Notification notification = notificationRepository.findById(notificationId)
				.orElseThrow(() -> new NotFoundException("notification not found: " + notificationId));
		if (!notification.getRecipientUserId().equals(userId)) {
			throw new ForbiddenException("not your notification: " + notificationId);
		}
		notification.setRead(true);
		notificationRepository.save(notification);
	}

	private NotificationResponse toResponse(Notification notification) {
		String actorUsername = null;
		if (notification.getActorUserId() != null) {
			actorUsername = userRepository.findById(notification.getActorUserId())
					.map(User::getUsername)
					.orElse(null);
		}
		return new NotificationResponse(notification.getId(), notification.getType(), notification.getActorUserId(),
				actorUsername, notification.getPostId(), notification.isRead(), notification.getCreatedAt());
	}

}
