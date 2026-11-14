package com.instaklon.moderationservice.storage;

/** Where the photo to moderate comes from. Read-only: this service never writes or deletes media. */
public interface MediaStorage {

	byte[] download(String key);

}
