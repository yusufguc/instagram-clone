package com.instaklon.user;

import com.instaklon.common.NotFoundException;
import com.instaklon.common.security.UserPrincipal;
import com.instaklon.user.dto.UserResponse;
import com.instaklon.user.dto.UserSummaryResponse;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class UserService {

	private static final int MAX_SEARCH_RESULTS = 20;

	private final UserRepository userRepository;

	public UserService(UserRepository userRepository) {
		this.userRepository = userRepository;
	}

	// Email and role are the token's (ADR-0017): a user created from user-events has neither in this table.
	public UserResponse getMe(UserPrincipal caller) {
		Long id = caller.getUserId();
		User user = userRepository.findById(id)
				.orElseThrow(() -> new NotFoundException("user not found: " + id));
		return toResponse(user, caller);
	}

	public UserResponse updatePrivacy(UserPrincipal caller, boolean privateAccount) {
		Long id = caller.getUserId();
		User user = userRepository.findById(id)
				.orElseThrow(() -> new NotFoundException("user not found: " + id));
		user.setPrivateAccount(privateAccount);
		return toResponse(userRepository.save(user), caller);
	}

	public List<UserSummaryResponse> searchUsers(String query) {
		String trimmed = query.trim();
		// An empty query would match every user.
		if (trimmed.isEmpty()) {
			return List.of();
		}
		return userRepository.findByUsernameContainingIgnoreCaseOrderByUsernameAsc(trimmed, PageRequest.of(0, MAX_SEARCH_RESULTS)).stream()
				.map(this::toSummary)
				.toList();
	}

	private UserResponse toResponse(User user, UserPrincipal caller) {
		return new UserResponse(user.getId(), user.getUsername(), caller.getUsername(),
				user.isPrivateAccount(), caller.getRole(), user.getCreatedAt());
	}

	private UserSummaryResponse toSummary(User user) {
		return new UserSummaryResponse(user.getId(), user.getUsername(), user.isPrivateAccount(), user.getCreatedAt());
	}

}
