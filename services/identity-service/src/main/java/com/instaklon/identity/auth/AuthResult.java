package com.instaklon.identity.auth;

/**
 * What the auth service hands back: the controller puts the access token in
 * the response body and the refresh token in an httpOnly cookie, so the
 * refresh token never reaches JavaScript.
 */
public record AuthResult(String accessToken, String refreshToken, Long userId, String username) {
}
