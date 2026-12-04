package com.instaklon.common.security;

import com.instaklon.user.Role;

/** What a verified access token says about its holder. */
public record TokenClaims(Long userId, String email, Role role) {
}
