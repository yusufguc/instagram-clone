package com.instaklon.moderation;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Always returns SAFE, without looking at the image. Active unless the
 * "nsfw-model" profile selects RealNsfwChecker.
 */
@Component
@Profile("!nsfw-model")
public class StubNsfwChecker implements NsfwChecker {

	@Override
	public NsfwVerdict check(byte[] image) {
		return NsfwVerdict.SAFE;
	}

}
