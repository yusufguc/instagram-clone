package com.instaklon.mediaservice.api;

/** No upload slot became free within the wait; the client may try again in a moment. */
class UploadBusyException extends RuntimeException {

	UploadBusyException() {
		super("photo service is busy, try again");
	}

}
