package com.instaklon.user.dto;

public record AuthResponse(String accessToken, String refreshToken, Long userId, String username) {
}
