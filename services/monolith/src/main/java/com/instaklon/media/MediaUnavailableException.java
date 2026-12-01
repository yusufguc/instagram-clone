package com.instaklon.media;

/**
 * media-service did not answer: unreachable, too slow, failed, or its circuit is open. The API answers 503 (ADR-0014).
 * The message is for the log, the response carries a generic one.
 */
public class MediaUnavailableException extends RuntimeException {

	public MediaUnavailableException(String message, Throwable cause) {
		super(message, cause);
	}

}
