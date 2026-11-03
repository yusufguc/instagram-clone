package com.instaklon.common.security;

import com.instaklon.user.Role;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * What the request filter needs to know about a user, and what the user cache holds: who they are and what they may
 * do. Never the password hash: Redis is easier to reach than the database, and only signing in needs the hash.
 * Not a record: the cache's JSON carries a type tag only for classes that are not final.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class AuthUser {

	private Long id;
	private String email;
	private Role role;

}
