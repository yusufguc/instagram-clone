package com.instaklon.moderationservice.nsfw;

import com.instaklon.events.moderation.ModerationVerdict;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RealNsfwCheckerTest {

	private static final double FLAGGED = 0.4;
	private static final double REJECTED = 0.7;

	@Test
	void scoreBelowFlaggedThresholdIsSafe() {
		assertThat(RealNsfwChecker.toVerdict(0.0, FLAGGED, REJECTED)).isEqualTo(ModerationVerdict.SAFE);
		assertThat(RealNsfwChecker.toVerdict(0.39, FLAGGED, REJECTED)).isEqualTo(ModerationVerdict.SAFE);
	}

	@Test
	void scoreBetweenThresholdsIsFlagged() {
		assertThat(RealNsfwChecker.toVerdict(0.4, FLAGGED, REJECTED)).isEqualTo(ModerationVerdict.FLAGGED);
		assertThat(RealNsfwChecker.toVerdict(0.69, FLAGGED, REJECTED)).isEqualTo(ModerationVerdict.FLAGGED);
	}

	@Test
	void scoreAtOrAboveRejectedThresholdIsRejected() {
		assertThat(RealNsfwChecker.toVerdict(0.7, FLAGGED, REJECTED)).isEqualTo(ModerationVerdict.REJECTED);
		assertThat(RealNsfwChecker.toVerdict(1.0, FLAGGED, REJECTED)).isEqualTo(ModerationVerdict.REJECTED);
	}

}
