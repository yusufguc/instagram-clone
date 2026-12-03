package com.instaklon.identity.auth.dto;

/** The body of register, login and refresh: the monolith's three fields (the refresh token travels in the cookie). */
public record AuthResponse(String accessToken, Long userId, String username) {
}
