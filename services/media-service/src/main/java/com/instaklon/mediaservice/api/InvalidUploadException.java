package com.instaklon.mediaservice.api;

/** The upload is not a usable image; the message is safe to show to the user. Answered with 400. */
public class InvalidUploadException extends RuntimeException {

	public InvalidUploadException(String message) {
		super(message);
	}

}
