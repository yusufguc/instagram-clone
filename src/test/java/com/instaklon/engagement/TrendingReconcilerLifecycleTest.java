package com.instaklon.engagement;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class TrendingReconcilerLifecycleTest {

	private final TrendingReconciler reconciler = new TrendingReconciler(mock(LikeRepository.class), mock(TrendingService.class),
			Duration.ofHours(1), Duration.ofHours(1), Duration.ofSeconds(1));

	@AfterEach
	void stop() {
		reconciler.stop();
	}

	@Test
	void itRunsOnceStartedAndStartingTwiceIsHarmless() {
		assertThat(reconciler.isRunning()).isFalse();

		reconciler.start();
		reconciler.start();

		assertThat(reconciler.isRunning()).isTrue();
	}

	@Test
	void itStopsAndCanBeStartedAgain() {
		reconciler.start();
		reconciler.stop();
		assertThat(reconciler.isRunning()).isFalse();

		reconciler.start();
		assertThat(reconciler.isRunning()).isTrue();
	}

}
