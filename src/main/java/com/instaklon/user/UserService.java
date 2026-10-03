package com.instaklon.user;

import com.instaklon.common.NotFoundException;
import com.instaklon.user.dto.UserResponse;
import com.instaklon.user.dto.UserSummaryResponse;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class UserService {

	private final UserRepository userRepository;

	public UserService(UserRepository userRepository) {
		this.userRepository = userRepository;
	}

	public UserResponse getMe(Long id) {
		User user = userRepository.findById(id)
				.orElseThrow(() -> new NotFoundException("user not found: " + id));
		return toResponse(user);
	}

	// Public profile view — no email, unlike getMe(). Anyone can look up
	// another user's id/username/privacy/join-date, but not their email.
	public UserSummaryResponse getPublicProfile(Long id) {
		User user = userRepository.findById(id)
				.orElseThrow(() -> new NotFoundException("user not found: " + id));
		return toSummary(user);
	}

	public UserResponse updatePrivacy(Long id, boolean privateAccount) {
		User user = userRepository.findById(id)
				.orElseThrow(() -> new NotFoundException("user not found: " + id));
		user.setPrivateAccount(privateAccount);
		return toResponse(userRepository.save(user));
	}

	public List<UserSummaryResponse> searchUsers(String query) {
		return userRepository.findByUsernameContainingIgnoreCase(query).stream()
				.map(this::toSummary)
				.toList();
	}

	private UserResponse toResponse(User user) {
		return new UserResponse(user.getId(), user.getUsername(), user.getEmail(),
				user.isPrivateAccount(), user.getCreatedAt());
	}

	private UserSummaryResponse toSummary(User user) {
		return new UserSummaryResponse(user.getId(), user.getUsername(), user.isPrivateAccount(), user.getCreatedAt());
	}

}
