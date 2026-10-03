package com.instaklon.user;

import com.instaklon.common.security.UserPrincipal;
import com.instaklon.user.dto.UpdatePrivacyRequest;
import com.instaklon.user.dto.UserResponse;
import com.instaklon.user.dto.UserSummaryResponse;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/users")
public class UserController {

	private final UserService userService;

	public UserController(UserService userService) {
		this.userService = userService;
	}

	@GetMapping("/search")
	public List<UserSummaryResponse> search(@RequestParam String q) {
		return userService.searchUsers(q);
	}

	@GetMapping("/me")
	public UserResponse getMe(@AuthenticationPrincipal UserPrincipal principal) {
		return userService.getMe(principal.getUserId());
	}

	@GetMapping("/{id}")
	public UserSummaryResponse getUser(@PathVariable Long id) {
		return userService.getPublicProfile(id);
	}

	@PatchMapping("/me/privacy")
	public UserResponse updatePrivacy(@AuthenticationPrincipal UserPrincipal principal,
			@Valid @RequestBody UpdatePrivacyRequest request) {
		return userService.updatePrivacy(principal.getUserId(), request.privateAccount());
	}

}
