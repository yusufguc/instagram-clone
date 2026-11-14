package com.instaklon.moderationservice.nsfw;

import com.instaklon.events.moderation.ModerationVerdict;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Always returns SAFE, without looking at the image. Only active under the
 * "test" profile so integration tests run without the nsfw-model service.
 */
@Component
@Profile("test")
public class StubNsfwChecker implements NsfwChecker {

	@Override
	public NsfwAssessment check(byte[] image) {
		return new NsfwAssessment(0.0, ModerationVerdict.SAFE);
	}

}
