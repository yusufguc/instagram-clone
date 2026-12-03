package com.instaklon.identity.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * The refresh token lives in an httpOnly cookie so script (and so XSS) can't
 * read it. SameSite=Strict keeps it off cross-site requests; Path limits it to
 * the auth endpoints, the only ones that need it.
 */
@Component
public class RefreshCookies {

	public static final String NAME = "refresh_token";

	private final boolean secure;
	private final Duration maxAge;

	public RefreshCookies(@Value("${app.auth.cookie-secure}") boolean secure,
			@Value("${jwt.refresh-expiration-ms}") long refreshExpirationMs) {
		this.secure = secure;
		this.maxAge = Duration.ofMillis(refreshExpirationMs);
	}

	public ResponseCookie issue(String refreshToken) {
		return base(refreshToken).maxAge(maxAge).build();
	}

	public ResponseCookie clear() {
		return base("").maxAge(Duration.ZERO).build();
	}

	private ResponseCookie.ResponseCookieBuilder base(String value) {
		return ResponseCookie.from(NAME, value)
				.httpOnly(true)
				.secure(secure)
				.sameSite("Strict")
				.path("/api/auth");
	}

}
