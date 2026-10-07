package com.instaklon.common.security;

import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

@Service
public class CustomUserDetailsService implements UserDetailsService {

	private final CachedUserLookup cachedUserLookup;

	public CustomUserDetailsService(CachedUserLookup cachedUserLookup) {
		this.cachedUserLookup = cachedUserLookup;
	}

	@Override
	public UserDetails loadUserByUsername(String email) throws UsernameNotFoundException {
		return new UserPrincipal(cachedUserLookup.findByEmail(email));
	}

}
