package com.instaklon.moderationservice.storage;

/**
 * media-service could not be reached or did not answer in time: the status UNAVAILABLE or DEADLINE_EXCEEDED, or the
 * circuit breaker is open and no call was made. Unlike a missing photo this says nothing about the photo itself, so the
 * photo's message is skipped, not dead-lettered (ADR-0014).
 */
public class MediaUnavailableException extends RuntimeException {

	public MediaUnavailableException(String message, Throwable cause) {
		super(message, cause);
	}

}
