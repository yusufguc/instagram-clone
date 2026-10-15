package com.instaklon.user;

import com.instaklon.common.NotFoundException;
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

	public UserResponse getMe(Long id) {
		User user = userRepository.findById(id)
				.orElseThrow(() -> new NotFoundException("user not found: " + id));
		return toResponse(user);
	}

	public UserResponse updatePrivacy(Long id, boolean privateAccount) {
		User user = userRepository.findById(id)
				.orElseThrow(() -> new NotFoundException("user not found: " + id));
		user.setPrivateAccount(privateAccount);
		return toResponse(userRepository.save(user));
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

	private UserResponse toResponse(User user) {
		return new UserResponse(user.getId(), user.getUsername(), user.getEmail(),
				user.isPrivateAccount(), user.getRole(), user.getCreatedAt());
	}

	private UserSummaryResponse toSummary(User user) {
		return new UserSummaryResponse(user.getId(), user.getUsername(), user.isPrivateAccount(), user.getCreatedAt());
	}

}
