package com.instaklon.identitymove;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The freeze of ADR-0017 step 4: while it is on, {@code /api/auth/**} answers 503 and nothing else changes, so no account
 * is created and no refresh token rotates while they are copied to identity-service. Switched on by the setting
 * {@code app.auth.frozen} (INSTAKLON_AUTH_FROZEN, so a restart stays frozen) or at runtime on the management port
 * ({@link AuthFreezeEndpoint}). Dormant by default.
 */
@Component
public class AuthFreeze {

	private static final Logger log = LoggerFactory.getLogger(AuthFreeze.class);

	private final AtomicBoolean frozen;
	private final AtomicBoolean exporting = new AtomicBoolean();
	private final Duration retryAfter;

	public AuthFreeze(@Value("${app.auth.frozen:false}") boolean frozen,
			@Value("${app.auth.frozen-retry-after:PT5S}") Duration retryAfter) {
		this.frozen = new AtomicBoolean(frozen);
		this.retryAfter = retryAfter;
		if (frozen) {
			log.warn("Sign-in, registration, refresh and logout are frozen (app.auth.frozen): /api/auth/** answers 503");
		}
	}

	public boolean isFrozen() {
		return frozen.get();
	}

	/** Seconds a client is told to wait ({@code Retry-After}), at least one. */
	public long retryAfterSeconds() {
		return Math.max(1, retryAfter.toSeconds());
	}

	public void freeze() {
		if (!frozen.getAndSet(true)) {
			log.warn("Auth frozen at runtime: /api/auth/** now answers 503");
		}
	}

	/** Refused (false) while an export is running: a token rotating mid-copy would be copied in two versions. */
	public boolean unfreeze() {
		if (exporting.get()) {
			return false;
		}
		if (frozen.getAndSet(false)) {
			log.warn("Auth unfrozen at runtime");
		}
		return true;
	}

	boolean beginExport() {
		return exporting.compareAndSet(false, true);
	}

	void endExport() {
		exporting.set(false);
	}

}
