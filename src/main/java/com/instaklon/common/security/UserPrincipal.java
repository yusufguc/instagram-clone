package com.instaklon.common.security;

import com.instaklon.user.Role;
import com.instaklon.user.User;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.List;

public class UserPrincipal implements UserDetails {

	private final Long id;
	private final String email;
	private final Role role;
	// Only present when the principal comes from the database (signing in); a token-authenticated request has none.
	private final String passwordHash;

	public UserPrincipal(User user) {
		this.id = user.getId();
		this.email = user.getEmail();
		this.role = user.getRole();
		this.passwordHash = user.getPasswordHash();
	}

	public UserPrincipal(AuthUser user) {
		this.id = user.getId();
		this.email = user.getEmail();
		this.role = user.getRole();
		this.passwordHash = null;
	}

	public Long getUserId() {
		return id;
	}

	@Override
	public Collection<? extends GrantedAuthority> getAuthorities() {
		return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
	}

	@Override
	public String getPassword() {
		return passwordHash;
	}

	@Override
	public String getUsername() {
		return email;
	}

}
