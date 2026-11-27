package com.instaklon.mediaservice.storage;

/** Storage answered, and there is no such object. */
public class ObjectMissingException extends RuntimeException {

	public ObjectMissingException(String key) {
		super("no such object: " + key);
	}

}
