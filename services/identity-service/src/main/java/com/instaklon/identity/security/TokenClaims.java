package com.instaklon.identity.security;

import com.instaklon.identity.user.Role;

/** What a verified access token says about its holder. */
public record TokenClaims(Long userId, String email, Role role) {
}
