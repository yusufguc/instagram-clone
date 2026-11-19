package com.instaklon.moderationservice.storage;

/** Where the photo to moderate comes from. Read-only: this service never writes or deletes media. */
public interface MediaStorage {

	byte[] download(String key);

	/** A time-limited link the browser can load the photo from (the admin queue shows it). */
	String presignedUrl(String key);

}
