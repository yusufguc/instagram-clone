package com.instaklon.notificationservice.api;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * The method names are the operation ids of the API document, and the frontend's generated client names its calls after
 * them: they are the names core-service used (getNotifications, unreadCount, markAllRead, markRead).
 * The URLs core-service served (the browser does not know the service moved); the gateway routes them here.
 */
@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

	private final NotificationService notifications;

	public NotificationController(NotificationService notifications) {
		this.notifications = notifications;
	}

	@GetMapping
	public List<NotificationResponse> getNotifications(@AuthenticationPrincipal Jwt user, @RequestParam(defaultValue = "50") int limit,
			@RequestParam(required = false) Long before) {
		return notifications.list(userId(user), limit, before);
	}

	@GetMapping("/unread-count")
	public UnreadCountResponse unreadCount(@AuthenticationPrincipal Jwt user) {
		return notifications.countUnread(userId(user));
	}

	@PostMapping("/read-all")
	public ResponseEntity<Void> markAllRead(@AuthenticationPrincipal Jwt user) {
		notifications.markAllRead(userId(user));
		return ResponseEntity.noContent().build();
	}

	@PostMapping("/{id}/read")
	public ResponseEntity<Void> markRead(@AuthenticationPrincipal Jwt user, @PathVariable Long id) {
		notifications.markRead(id, userId(user));
		return ResponseEntity.noContent().build();
	}

	/** identity-service puts the user id in the token's subject. */
	private static long userId(Jwt user) {
		return Long.parseLong(user.getSubject());
	}

}
