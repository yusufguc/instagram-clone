package com.instaklon.identity.auth;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RefreshCookiesTest {

	private static final long SEVEN_DAYS_MS = 604_800_000L;

	@Test
	void secureFlagIsAddedWhenEnabled() {
		String cookie = new RefreshCookies(true, SEVEN_DAYS_MS).issue("abc").toString();

		assertThat(cookie).contains("refresh_token=abc", "Secure", "HttpOnly", "SameSite=Strict", "Path=/api/auth");
	}

	@Test
	void secureFlagIsAbsentWhenDisabled() {
		String cookie = new RefreshCookies(false, SEVEN_DAYS_MS).issue("abc").toString();

		assertThat(cookie).doesNotContain("Secure");
	}

	@Test
	void clearingExpiresTheCookieImmediatelyWithTheSameScope() {
		String cookie = new RefreshCookies(true, SEVEN_DAYS_MS).clear().toString();

		assertThat(cookie).contains("refresh_token=;", "Max-Age=0", "Path=/api/auth", "HttpOnly");
	}

}
