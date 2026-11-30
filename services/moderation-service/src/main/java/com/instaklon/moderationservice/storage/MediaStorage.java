package com.instaklon.moderationservice.storage;

import java.util.Collection;
import java.util.Map;

/** Where the photo to moderate comes from: media-service. Read-only: this service never writes or deletes media. */
public interface MediaStorage {

	/**
	 * @throws MediaUnavailableException media-service cannot be reached, is too slow, or its circuit is open
	 * @throws MediaNotFoundException there is no photo under this key
	 */
	byte[] download(String key);

	/**
	 * Time-limited links the browser can load the photos from (the admin queue shows them), for all of a page's keys in one
	 * call: key to link. A key that is not in the answer has no link. Keys are signed as given, whether the photo exists is
	 * not checked.
	 *
	 * @throws MediaUnavailableException media-service cannot be reached, is too slow, or its circuit is open
	 */
	Map<String, String> presignedUrls(Collection<String> keys);

}
