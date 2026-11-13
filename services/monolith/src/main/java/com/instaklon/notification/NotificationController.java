package com.instaklon.notification;

import com.instaklon.common.security.UserPrincipal;
import com.instaklon.notification.dto.NotificationResponse;
import com.instaklon.notification.dto.UnreadCountResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

	private final NotificationService notificationService;

	public NotificationController(NotificationService notificationService) {
		this.notificationService = notificationService;
	}

	@GetMapping
	public List<NotificationResponse> getNotifications(@AuthenticationPrincipal UserPrincipal principal,
			@RequestParam(defaultValue = "50") int limit, @RequestParam(required = false) Long before) {
		return notificationService.getNotifications(principal.getUserId(), limit, before);
	}

	@GetMapping("/unread-count")
	public UnreadCountResponse unreadCount(@AuthenticationPrincipal UserPrincipal principal) {
		return notificationService.countUnread(principal.getUserId());
	}

	@PostMapping("/read-all")
	public ResponseEntity<Void> markAllRead(@AuthenticationPrincipal UserPrincipal principal) {
		notificationService.markAllRead(principal.getUserId());
		return ResponseEntity.noContent().build();
	}

	@PostMapping("/{id}/read")
	public ResponseEntity<Void> markRead(@AuthenticationPrincipal UserPrincipal principal, @PathVariable Long id) {
		notificationService.markRead(id, principal.getUserId());
		return ResponseEntity.noContent().build();
	}

}
