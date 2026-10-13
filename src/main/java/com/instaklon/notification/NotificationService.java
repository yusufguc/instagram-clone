package com.instaklon.notification;

import com.instaklon.common.ForbiddenException;
import com.instaklon.common.NotFoundException;
import com.instaklon.notification.dto.NotificationResponse;
import com.instaklon.notification.dto.UnreadCountResponse;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;
import com.instaklon.user.User;
import com.instaklon.user.UserRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class NotificationService {

	private static final int MAX_NOTIFICATIONS = 100;

	private final NotificationRepository notificationRepository;
	private final UserRepository userRepository;

	public NotificationService(NotificationRepository notificationRepository, UserRepository userRepository) {
		this.notificationRepository = notificationRepository;
		this.userRepository = userRepository;
	}

	public List<NotificationResponse> getNotifications(Long userId, int limit) {
		List<Notification> notifications = notificationRepository.findByRecipientUserIdOrderByCreatedAtDescIdDesc(
				userId, PageRequest.of(0, Math.max(1, Math.min(limit, MAX_NOTIFICATIONS))));

		List<Long> actorIds = notifications.stream()
				.map(Notification::getActorUserId)
				.filter(id -> id != null)
				.distinct()
				.toList();
		Map<Long, String> usernamesByActorId = userRepository.findAllById(actorIds).stream()
				.collect(Collectors.toMap(User::getId, User::getUsername));

		return notifications.stream()
				.map(notification -> toResponse(notification, usernamesByActorId.get(notification.getActorUserId())))
				.toList();
	}

	public UnreadCountResponse countUnread(Long userId) {
		return new UnreadCountResponse(notificationRepository.countByRecipientUserIdAndReadFalse(userId));
	}

	@Transactional
	public void markAllRead(Long userId) {
		notificationRepository.markAllRead(userId);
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

	private NotificationResponse toResponse(Notification notification, String actorUsername) {
		return new NotificationResponse(notification.getId(), notification.getType(), notification.getActorUserId(),
				actorUsername, notification.getPostId(), notification.isRead(), notification.getCreatedAt());
	}

}
