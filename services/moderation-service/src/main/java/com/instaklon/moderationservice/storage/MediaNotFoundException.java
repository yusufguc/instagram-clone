package com.instaklon.moderationservice.storage;

/** media-service answered NOT_FOUND: there is no such photo. A real error of the message, so it goes to the error handler. */
public class MediaNotFoundException extends RuntimeException {

	public MediaNotFoundException(String key, Throwable cause) {
		super("no such media: " + key, cause);
	}

}
