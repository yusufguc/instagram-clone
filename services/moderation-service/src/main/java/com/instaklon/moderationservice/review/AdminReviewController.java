package com.instaklon.moderationservice.review;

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

/** The URLs the monolith used to serve (the browser does not know the service moved); the gateway routes them here. */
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

	@PostMapping("/posts/{id}/approve")
	public ResponseEntity<Void> approve(@AuthenticationPrincipal Jwt admin, @PathVariable Long id) {
		reviews.approve(id, Long.valueOf(admin.getSubject()));
		return ResponseEntity.noContent().build();
	}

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
