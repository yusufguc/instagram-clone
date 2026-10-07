package com.instaklon.common.security;

import com.instaklon.user.User;
import com.instaklon.user.UserRepository;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

/**
 * A separate bean (not a method on CustomUserDetailsService) so @Cacheable
 * goes through Spring's proxy instead of being skipped by same-class
 * self-invocation. JwtAuthenticationFilter runs on every request, so this
 * removes a DB round-trip from every single authenticated call.
 */
@Service
public class CachedUserLookup {

	private final UserRepository userRepository;

	public CachedUserLookup(UserRepository userRepository) {
		this.userRepository = userRepository;
	}

	@Cacheable(cacheNames = "usersByEmail", key = "#email")
	public User findByEmail(String email) {
		return userRepository.findByEmail(email)
				.orElseThrow(() -> new UsernameNotFoundException("user not found: " + email));
	}

}
