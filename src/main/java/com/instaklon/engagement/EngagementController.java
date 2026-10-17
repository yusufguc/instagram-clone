package com.instaklon.engagement;

import com.instaklon.common.security.UserPrincipal;
import com.instaklon.engagement.dto.CommentRequest;
import com.instaklon.engagement.dto.CommentResponse;
import com.instaklon.engagement.dto.LikeResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/posts/{id}")
public class EngagementController {

	private final EngagementService engagementService;

	public EngagementController(EngagementService engagementService) {
		this.engagementService = engagementService;
	}

	@PostMapping("/like")
	public LikeResponse like(@AuthenticationPrincipal UserPrincipal principal, @PathVariable Long id) {
		return engagementService.like(id, principal.getUserId());
	}

	@DeleteMapping("/like")
	public LikeResponse unlike(@AuthenticationPrincipal UserPrincipal principal, @PathVariable Long id) {
		return engagementService.unlike(id, principal.getUserId());
	}

	@PostMapping("/comments")
	public ResponseEntity<CommentResponse> addComment(@AuthenticationPrincipal UserPrincipal principal,
			@PathVariable Long id, @Valid @RequestBody CommentRequest request) {
		return ResponseEntity.status(HttpStatus.CREATED)
				.body(engagementService.addComment(id, principal.getUserId(), request.body()));
	}

	@GetMapping("/comments")
	public List<CommentResponse> getComments(@AuthenticationPrincipal UserPrincipal principal, @PathVariable Long id,
			@RequestParam(defaultValue = "20") int limit, @RequestParam(required = false) Long before) {
		return engagementService.getComments(id, principal.getUserId(), limit, before);
	}

}
