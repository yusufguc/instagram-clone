package com.instaklon.identity.ratelimit;

import com.instaklon.identity.common.TooManyRequestsException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Locale;

/**
 * What is allowed at the doors of the system. Failed sign-ins are counted per address and email: after a few in a row
 * the account is locked for the rest of the window, even for the right password (otherwise the lock only slows a
 * guesser down by one request); a sign-in that works starts the count again. Registrations are counted per address.
 * The address is the one the connection comes from; behind a reverse proxy that is the proxy's, so the proxy's
 * forwarded address must be trusted (server.forward-headers-strategy) for this to tell clients apart.
 */
@Component
public class AuthRateLimits {

	private final RateLimiter limiter;
	private final int loginFailures;
	private final Duration loginFailureWindow;
	private final int loginFailuresPerAddress;
	private final int registerPerAddress;
	private final Duration registerWindow;

	public AuthRateLimits(RateLimiter limiter,
			@Value("${app.ratelimit.login-failures:5}") int loginFailures,
			@Value("${app.ratelimit.login-failure-window:PT15M}") Duration loginFailureWindow,
			@Value("${app.ratelimit.login-failures-per-ip:30}") int loginFailuresPerAddress,
			@Value("${app.ratelimit.register-per-ip:10}") int registerPerAddress,
			@Value("${app.ratelimit.register-window:PT1H}") Duration registerWindow) {
		this.limiter = limiter;
		this.loginFailures = loginFailures;
		this.loginFailureWindow = loginFailureWindow;
		this.loginFailuresPerAddress = loginFailuresPerAddress;
		this.registerPerAddress = registerPerAddress;
		this.registerWindow = registerWindow;
	}

	private static String loginKey(String address, String email) {
		return "login-fail:" + address + ":" + email.toLowerCase(Locale.ROOT);
	}

	private static String addressKey(String address) {
		return "login-fail-address:" + address;
	}

	public void beforeLogin(String address, String email) {
		String key = loginKey(address, email);
		if (limiter.count(key) >= loginFailures) {
			throw new TooManyRequestsException("too many failed sign-ins, try again later", limiter.secondsLeft(key));
		}
		// A few tries at each of many accounts never lock any one of them, so the address is counted too. A sign-in that
		// works does not clear this count: otherwise a guesser with one account of their own could keep resetting it.
		String addressKey = addressKey(address);
		if (limiter.count(addressKey) >= loginFailuresPerAddress) {
			throw new TooManyRequestsException("too many failed sign-ins from this address, try again later", limiter.secondsLeft(addressKey));
		}
	}

	public void loginFailed(String address, String email) {
		limiter.hit(loginKey(address, email), loginFailureWindow);
		limiter.hit(addressKey(address), loginFailureWindow);
	}

	public void loginSucceeded(String address, String email) {
		limiter.reset(loginKey(address, email));
	}

	public void beforeRegister(String address) {
		String key = "register:" + address;
		if (limiter.hit(key, registerWindow) > registerPerAddress) {
			throw new TooManyRequestsException("too many registrations from this address, try again later", limiter.secondsLeft(key));
		}
	}

}
