package com.instaklon.identity.auth;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Like the outbox relay, the cleaner starts and stops with the application and never holds its shutdown up. */
class RefreshTokenCleanerLifecycleTest {

	private final RefreshTokenRepository repository = mock(RefreshTokenRepository.class);
	private RefreshTokenCleaner cleaner;

	@AfterEach
	void stop() {
		if (cleaner != null) {
			cleaner.stop();
		}
	}

	private RefreshTokenCleaner newCleaner() {
		PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
		when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		return new RefreshTokenCleaner(repository, transactions, Duration.ofMillis(20), Duration.ofDays(1), Duration.ofMillis(800));
	}

	private static void stuckLikeASocketRead(CountDownLatch release) {
		while (release.getCount() > 0) {
			try {
				release.await();
			}
			catch (InterruptedException ignored) {
				// a blocked socket read ignores interrupts too
			}
		}
	}

	@Test
	void itCleansPeriodicallyOnceStartedAndKeepsTheConfiguredAge() throws Exception {
		AtomicInteger runs = new AtomicInteger();
		Set<Instant> cutOffs = ConcurrentHashMap.newKeySet();
		when(repository.deleteStale(any())).thenAnswer(call -> {
			cutOffs.add(call.getArgument(0));
			runs.incrementAndGet();
			return 0;
		});
		cleaner = newCleaner();
		assertThat(cleaner.isRunning()).isFalse();
		Thread.sleep(100);
		assertThat(runs.get()).as("nothing before it is started").isZero();

		Instant before = Instant.now();
		cleaner.start();
		assertThat(cleaner.isRunning()).isTrue();
		long deadline = System.currentTimeMillis() + 5000;
		while (runs.get() < 3 && System.currentTimeMillis() < deadline) {
			Thread.sleep(20);
		}
		assertThat(runs.get()).isGreaterThanOrEqualTo(3);
		cutOffs.forEach(cutOff -> assertThat(cutOff).as("a day before now").isBetween(
				before.minus(Duration.ofDays(1)).minusSeconds(1), Instant.now().minus(Duration.ofDays(1)).plusSeconds(1)));

		cleaner.stop();
		assertThat(cleaner.isRunning()).isFalse();
		int atStop = runs.get();
		Thread.sleep(150);
		assertThat(runs.get()).as("no cleaning after stop").isEqualTo(atStop);
	}

	@Test
	void stoppingDoesNotWaitForARunStuckOnAnUnreachableDatabase() throws Exception {
		CountDownLatch stuck = new CountDownLatch(1);
		CountDownLatch never = new CountDownLatch(1);
		Thread[] worker = new Thread[1];
		when(repository.deleteStale(any())).thenAnswer(call -> {
			worker[0] = Thread.currentThread();
			stuck.countDown();
			stuckLikeASocketRead(never);
			return 0;
		});
		cleaner = newCleaner();
		cleaner.start();
		assertThat(stuck.await(5, TimeUnit.SECONDS)).isTrue();

		long started = System.nanoTime();
		cleaner.stop();

		assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
		assertThat(worker[0].isDaemon()).isTrue();
		assertThat(worker[0].getName()).isEqualTo("refresh-token-cleaner");
		never.countDown();
	}

	@Test
	void itCanBeRestartedAndStartingTwiceStillRunsOneWorker() throws Exception {
		Set<Thread> workers = ConcurrentHashMap.newKeySet();
		AtomicInteger runs = new AtomicInteger();
		when(repository.deleteStale(any())).thenAnswer(call -> {
			workers.add(Thread.currentThread());
			runs.incrementAndGet();
			return 0;
		});
		cleaner = newCleaner();
		cleaner.start();
		cleaner.start();
		long deadline = System.currentTimeMillis() + 5000;
		while (runs.get() < 8 && System.currentTimeMillis() < deadline) {
			Thread.sleep(20);
		}
		assertThat(workers).hasSize(1);

		cleaner.stop();
		cleaner.stop();
		int afterStop = runs.get();
		cleaner.start(); // a paused Spring context is started again
		deadline = System.currentTimeMillis() + 5000;
		while (runs.get() <= afterStop && System.currentTimeMillis() < deadline) {
			Thread.sleep(20);
		}
		assertThat(runs.get()).isGreaterThan(afterStop);
		assertThat(cleaner.isRunning()).isTrue();
	}

}
