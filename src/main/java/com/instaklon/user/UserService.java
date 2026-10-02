package com.instaklon.user;

import com.instaklon.common.NotFoundException;
import com.instaklon.user.dto.CreateUserRequest;
import com.instaklon.user.dto.UserResponse;
import org.springframework.stereotype.Service;

@Service
public class UserService {

	private final UserRepository userRepository;

	public UserService(UserRepository userRepository) {
		this.userRepository = userRepository;
	}

	public UserResponse createUser(CreateUserRequest request) {
		User user = User.builder()
				.username(request.username())
				.email(request.email())
				.build();
		return toResponse(userRepository.save(user));
	}

	public UserResponse getUser(Long id) {
		User user = userRepository.findById(id)
				.orElseThrow(() -> new NotFoundException("user not found: " + id));
		return toResponse(user);
	}

	private UserResponse toResponse(User user) {
		return new UserResponse(user.getId(), user.getUsername(), user.getEmail(), user.getCreatedAt());
	}

}
