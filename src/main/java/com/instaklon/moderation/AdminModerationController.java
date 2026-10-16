package com.instaklon.moderation;

import com.instaklon.common.security.UserPrincipal;
import com.instaklon.moderation.dto.FlaggedCountResponse;
import com.instaklon.post.dto.PostResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

// Guarded twice on purpose: by URL in SecurityConfig and here, so moving or adding an endpoint cannot
// quietly leave it open.
@RestController
@RequestMapping("/api/admin/moderation")
@PreAuthorize("hasRole('ADMIN')")
public class AdminModerationController {

	private final AdminModerationService moderationService;

	public AdminModerationController(AdminModerationService moderationService) {
		this.moderationService = moderationService;
	}

	@GetMapping("/flagged")
	public List<PostResponse> flagged(@AuthenticationPrincipal UserPrincipal principal,
			@RequestParam(defaultValue = "50") int limit) {
		return moderationService.getFlagged(principal.getUserId(), limit);
	}

	@GetMapping("/rejected")
	public List<PostResponse> rejected(@AuthenticationPrincipal UserPrincipal principal,
			@RequestParam(defaultValue = "30") int limit, @RequestParam(required = false) Long before) {
		return moderationService.getRejected(principal.getUserId(), limit, before);
	}

	@PostMapping("/posts/{id}/restore")
	public ResponseEntity<Void> restore(@AuthenticationPrincipal UserPrincipal principal, @PathVariable Long id) {
		moderationService.restore(id, principal.getUserId());
		return ResponseEntity.noContent().build();
	}

	@GetMapping("/flagged/count")
	public FlaggedCountResponse count() {
		return moderationService.countFlagged();
	}

	@PostMapping("/posts/{id}/approve")
	public ResponseEntity<Void> approve(@AuthenticationPrincipal UserPrincipal principal, @PathVariable Long id) {
		moderationService.approve(id, principal.getUserId());
		return ResponseEntity.noContent().build();
	}

	@PostMapping("/posts/{id}/reject")
	public ResponseEntity<Void> reject(@AuthenticationPrincipal UserPrincipal principal, @PathVariable Long id) {
		moderationService.reject(id, principal.getUserId());
		return ResponseEntity.noContent().build();
	}

}
