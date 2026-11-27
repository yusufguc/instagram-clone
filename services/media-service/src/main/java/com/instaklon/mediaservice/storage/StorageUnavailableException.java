package com.instaklon.mediaservice.storage;

/** Storage could not be asked, or failed while answering (anything but "no such object"). */
public class StorageUnavailableException extends RuntimeException {

	public StorageUnavailableException(String message, Throwable cause) {
		super(message, cause);
	}

}
