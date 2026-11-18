package com.instaklon.gateway.auth;

/** There is no usable key set to check a token against (never fetched, and fetching just failed or was just tried). */
final class JwkSetUnavailableException extends RuntimeException {

	JwkSetUnavailableException(String message, Throwable cause) {
		super(message, cause);
	}

}
