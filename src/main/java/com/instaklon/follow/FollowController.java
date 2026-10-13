package com.instaklon.follow;

import com.instaklon.common.security.UserPrincipal;
import com.instaklon.follow.dto.FollowRequestResponse;
import com.instaklon.follow.dto.PendingCountResponse;
import com.instaklon.follow.dto.FollowResponse;
import com.instaklon.user.dto.UserSummaryResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class FollowController {

	private final FollowService followService;

	public FollowController(FollowService followService) {
		this.followService = followService;
	}

	@PostMapping("/api/users/{id}/follow")
	public ResponseEntity<FollowResponse> follow(@AuthenticationPrincipal UserPrincipal principal,
			@PathVariable Long id) {
		return ResponseEntity.status(HttpStatus.CREATED).body(followService.follow(principal.getUserId(), id));
	}

	@DeleteMapping("/api/users/{id}/follow")
	public ResponseEntity<Void> unfollow(@AuthenticationPrincipal UserPrincipal principal, @PathVariable Long id) {
		followService.unfollow(principal.getUserId(), id);
		return ResponseEntity.noContent().build();
	}

	@GetMapping("/api/users/{id}/followers")
	public List<UserSummaryResponse> getFollowers(@AuthenticationPrincipal UserPrincipal principal,
			@PathVariable Long id) {
		return followService.getFollowers(id, principal.getUserId());
	}

	@GetMapping("/api/users/{id}/following")
	public List<UserSummaryResponse> getFollowing(@AuthenticationPrincipal UserPrincipal principal,
			@PathVariable Long id) {
		return followService.getFollowing(id, principal.getUserId());
	}

	@GetMapping("/api/follow-requests/count")
	public PendingCountResponse countPendingRequests(@AuthenticationPrincipal UserPrincipal principal) {
		return followService.countPendingRequests(principal.getUserId());
	}

	@GetMapping("/api/follow-requests")
	public List<FollowRequestResponse> getPendingRequests(@AuthenticationPrincipal UserPrincipal principal) {
		return followService.getPendingRequests(principal.getUserId());
	}

	@PostMapping("/api/follow-requests/{id}/approve")
	public FollowResponse approve(@AuthenticationPrincipal UserPrincipal principal, @PathVariable Long id) {
		return followService.approve(id, principal.getUserId());
	}

	@PostMapping("/api/follow-requests/{id}/reject")
	public ResponseEntity<Void> reject(@AuthenticationPrincipal UserPrincipal principal, @PathVariable Long id) {
		followService.reject(id, principal.getUserId());
		return ResponseEntity.noContent().build();
	}

}
