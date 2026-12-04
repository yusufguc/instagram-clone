package com.instaklon.profile;

import com.instaklon.common.security.UserPrincipal;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.profile.dto.ProfileResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class ProfileController {

	private final ProfileService profileService;

	public ProfileController(ProfileService profileService) {
		this.profileService = profileService;
	}

	@GetMapping("/api/users/{id}")
	public ProfileResponse getProfile(@AuthenticationPrincipal UserPrincipal principal, @PathVariable Long id) {
		return profileService.getProfile(id, principal.getUserId());
	}

	@GetMapping("/api/users/{id}/posts")
	public List<PostResponse> getPosts(@AuthenticationPrincipal UserPrincipal principal, @PathVariable Long id,
			@RequestParam(defaultValue = "30") int limit,
			@RequestParam(required = false) Long before) {
		return profileService.getPosts(id, principal.getUserId(), limit, before);
	}

}
