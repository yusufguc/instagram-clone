package com.instaklon.moderationservice.review;

import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** The URLs core-service used to serve (the browser does not know the service moved); the gateway routes them here. */
// Guarded twice on purpose: by URL in SecurityConfig and here, so moving or adding an endpoint cannot quietly leave it open.
@RestController
@RequestMapping("/api/admin/moderation")
@PreAuthorize("hasRole('ADMIN')")
public class AdminReviewController {

	private final ReviewService reviews;

	public AdminReviewController(ReviewService reviews) {
		this.reviews = reviews;
	}

	@GetMapping("/flagged")
	public List<ReviewItemResponse> flagged(@RequestParam(defaultValue = "50") int limit) {
		return reviews.flagged(limit);
	}

	@GetMapping("/rejected")
	public List<ReviewItemResponse> rejected(@RequestParam(defaultValue = "30") int limit,
			@RequestParam(required = false) Long before) {
		return reviews.rejected(limit, before);
	}

	@GetMapping("/flagged/count")
	public FlaggedCountResponse count() {
		return reviews.countFlagged();
	}

	// approve_1 and reject_1 are the operation ids these two had when they lived in core-service, whose follow-request
	// endpoints are also called approve and reject: the generated client's names come from the joined document, where
	// they must stay different. Named here, not left to springdoc, because on its own this document has no clash.
	@Operation(operationId = "approve_1")
	@PostMapping("/posts/{id}/approve")
	public ResponseEntity<Void> approve(@AuthenticationPrincipal Jwt admin, @PathVariable Long id) {
		reviews.approve(id, Long.valueOf(admin.getSubject()));
		return ResponseEntity.noContent().build();
	}

	@Operation(operationId = "reject_1")
	@PostMapping("/posts/{id}/reject")
	public ResponseEntity<Void> reject(@AuthenticationPrincipal Jwt admin, @PathVariable Long id) {
		reviews.reject(id, Long.valueOf(admin.getSubject()));
		return ResponseEntity.noContent().build();
	}

	@PostMapping("/posts/{id}/restore")
	public ResponseEntity<Void> restore(@AuthenticationPrincipal Jwt admin, @PathVariable Long id) {
		reviews.restore(id, Long.valueOf(admin.getSubject()));
		return ResponseEntity.noContent().build();
	}

}
