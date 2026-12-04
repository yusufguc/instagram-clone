package com.instaklon.moderation;

import com.instaklon.outbox.OutboxPublisher;
import com.instaklon.post.PostRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class PendingPostSweeperLifecycleTest {

	private final PendingPostSweeper sweeper = new PendingPostSweeper(mock(PostRepository.class), mock(com.instaklon.user.UserRepository.class), mock(OutboxPublisher.class),
			mock(PlatformTransactionManager.class), Duration.ofHours(1), Duration.ofMinutes(5), 12, 100, Duration.ofSeconds(1), new io.micrometer.core.instrument.simple.SimpleMeterRegistry());

	@AfterEach
	void stop() {
		sweeper.stop();
	}

	@Test
	void itRunsOnceStartedAndStartingTwiceIsHarmless() {
		assertThat(sweeper.isRunning()).isFalse();

		sweeper.start();
		sweeper.start();

		assertThat(sweeper.isRunning()).isTrue();
	}

	@Test
	void itStopsAndCanBeStartedAgain() {
		sweeper.start();
		sweeper.stop();
		assertThat(sweeper.isRunning()).isFalse();

		sweeper.start();
		assertThat(sweeper.isRunning()).isTrue();
	}

	@Test
	void stoppingAnUnstartedSweeperIsHarmless() {
		sweeper.stop();
		assertThat(sweeper.isRunning()).isFalse();
	}

}
