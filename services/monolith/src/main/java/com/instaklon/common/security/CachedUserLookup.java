package com.instaklon.common.security;

import com.instaklon.user.User;
import com.instaklon.user.UserRepository;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

/**
 * A separate bean (not a method on a security class) so @Cacheable goes through Spring's proxy instead of being
 * skipped by same-class self-invocation. JwtAuthenticationFilter runs on every request, so this removes a DB
 * round-trip from every single authenticated call. What is cached is only {@link AuthUser} (no password hash).
 * The cache name changed together with the cached type, so entries of the old shape are never read as the new one.
 */
@Service
public class CachedUserLookup {

	private final UserRepository userRepository;

	public CachedUserLookup(UserRepository userRepository) {
		this.userRepository = userRepository;
	}

	@Cacheable(cacheNames = "authUsersByEmail", key = "#email")
	public AuthUser findByEmail(String email) {
		User user = userRepository.findByEmail(email)
				.orElseThrow(() -> new UsernameNotFoundException("user not found: " + email));
		return new AuthUser(user.getId(), user.getEmail(), user.getRole());
	}

}
