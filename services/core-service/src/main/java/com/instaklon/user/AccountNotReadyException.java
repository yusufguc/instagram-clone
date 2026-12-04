package com.instaklon.user;

/**
 * The caller's token is valid but their user row has not reached this service yet: users arrive through the user-events
 * topic, which is asynchronous. Nothing is wrong with the request, so the API answers 503 with a Retry-After and the client
 * tries again in a moment (a post saved now would travel with no author name, and moderation would skip it).
 */
public class AccountNotReadyException extends RuntimeException {

	public AccountNotReadyException(Long userId) {
		super("no user row yet for id " + userId);
	}

}
