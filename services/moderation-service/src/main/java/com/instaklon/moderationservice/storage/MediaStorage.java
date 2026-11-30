package com.instaklon.moderationservice.storage;

/** Where the photo to moderate comes from: media-service. Read-only: this service never writes or deletes media. */
public interface MediaStorage {

	/**
	 * @throws MediaUnavailableException media-service cannot be reached, is too slow, or its circuit is open
	 * @throws MediaNotFoundException there is no photo under this key
	 */
	byte[] download(String key);

	/** A time-limited link the browser can load the photo from (the admin queue shows it). */
	String presignedUrl(String key);

}
