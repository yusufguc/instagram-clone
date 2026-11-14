package com.instaklon.outbox;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The relay is part of the application's lifecycle: it starts and stops with it. Stopping must not wait for a
 * delivery round that is stuck on a database or Kafka that has gone away; otherwise shutting the application down
 * (or pausing a cached Spring context in a test run) would hang until the driver gives up, often 30 seconds.
 */
class OutboxRelayLifecycleTest {

	private final OutboxRepository repository = mock(OutboxRepository.class);
	private OutboxRelay relay;

	@AfterEach
	void stopRelay() {
		if (relay != null) {
			relay.stop();
		}
	}

	// A read on a socket whose peer has vanished ignores interrupts; waiting that ignores them stands in for it.
	private static void stuckLikeASocketRead(CountDownLatch release) {
		while (release.getCount() > 0) {
			try {
				release.await();
			}
			catch (InterruptedException ignored) {
				// keep waiting, as the real call would
			}
		}
	}

	@SuppressWarnings("unchecked")
	private OutboxRelay newRelay() {
		PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
		when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		return new OutboxRelay(repository, mock(KafkaTemplate.class), transactions, 100, Duration.ofSeconds(1),
				Duration.ofDays(1), 20, Duration.ofHours(1), Duration.ofMillis(800));
	}

	@Test
	void itPollsOnceStartedAndStopsPollingOnceStopped() throws Exception {
		AtomicInteger polls = new AtomicInteger();
		when(repository.lockUnsent(anyInt())).thenAnswer(call -> {
			polls.incrementAndGet();
			return List.of();
		});
		relay = newRelay();
		assertThat(relay.isRunning()).isFalse();
		Thread.sleep(150);
		assertThat(polls.get()).as("nothing runs before it is started").isZero();

		relay.start();
		assertThat(relay.isRunning()).isTrue();
		long deadline = System.currentTimeMillis() + 5000;
		while (polls.get() < 3 && System.currentTimeMillis() < deadline) {
			Thread.sleep(20);
		}
		assertThat(polls.get()).isGreaterThanOrEqualTo(3);

		relay.stop();
		assertThat(relay.isRunning()).isFalse();
		int atStop = polls.get();
		Thread.sleep(200);
		assertThat(polls.get()).as("no polling after stop").isEqualTo(atStop);
	}

	@Test
	void stoppingDoesNotWaitForARoundStuckOnAnUnreachableDatabase() throws Exception {
		CountDownLatch inTheStuckCall = new CountDownLatch(1);
		CountDownLatch neverReleased = new CountDownLatch(1);
		when(repository.lockUnsent(anyInt())).thenAnswer(call -> {
			inTheStuckCall.countDown();
			stuckLikeASocketRead(neverReleased);
			return List.of();
		});
		relay = newRelay();
		relay.start();
		assertThat(inTheStuckCall.await(5, TimeUnit.SECONDS)).isTrue();

		long started = System.nanoTime();
		relay.stop();
		Duration took = Duration.ofNanos(System.nanoTime() - started);

		assertThat(took).as("stop is bounded, not as long as the stuck call").isLessThan(Duration.ofSeconds(3));
		assertThat(relay.isRunning()).isFalse();
		neverReleased.countDown();
	}

	@Test
	void theStuckThreadIsADaemonSoItCannotKeepTheJvmAlive() throws Exception {
		CountDownLatch inTheStuckCall = new CountDownLatch(1);
		CountDownLatch neverReleased = new CountDownLatch(1);
		Thread[] worker = new Thread[1];
		when(repository.lockUnsent(anyInt())).thenAnswer(call -> {
			worker[0] = Thread.currentThread();
			inTheStuckCall.countDown();
			stuckLikeASocketRead(neverReleased);
			return List.of();
		});
		relay = newRelay();
		relay.start();
		assertThat(inTheStuckCall.await(5, TimeUnit.SECONDS)).isTrue();

		assertThat(worker[0].isDaemon()).isTrue();
		assertThat(worker[0].getName()).startsWith("outbox-relay");
		relay.stop();
		neverReleased.countDown();
	}

	@Test
	void itCanBeStartedAgainAfterBeingStopped() throws Exception {
		AtomicInteger polls = new AtomicInteger();
		when(repository.lockUnsent(anyInt())).thenAnswer(call -> {
			polls.incrementAndGet();
			return List.of();
		});
		relay = newRelay();
		relay.start();
		relay.stop();
		int afterFirstStop = polls.get();

		relay.start(); // Spring restarts a context it had paused
		long deadline = System.currentTimeMillis() + 5000;
		while (polls.get() <= afterFirstStop && System.currentTimeMillis() < deadline) {
			Thread.sleep(20);
		}
		assertThat(polls.get()).isGreaterThan(afterFirstStop);
		assertThat(relay.isRunning()).isTrue();
	}

	@Test
	void startingTwiceStillRunsASingleWorker() throws Exception {
		java.util.Set<Thread> workers = java.util.concurrent.ConcurrentHashMap.newKeySet();
		AtomicInteger polls = new AtomicInteger();
		when(repository.lockUnsent(anyInt())).thenAnswer(call -> {
			workers.add(Thread.currentThread());
			polls.incrementAndGet();
			return List.of();
		});
		relay = newRelay();
		relay.start();
		relay.start();
		long deadline = System.currentTimeMillis() + 5000;
		while (polls.get() < 10 && System.currentTimeMillis() < deadline) {
			Thread.sleep(20);
		}
		assertThat(workers).as("a second start must not add a second poller").hasSize(1);
	}

	@Test
	void startingTwiceAndStoppingTwiceIsHarmless() {
		when(repository.lockUnsent(anyInt())).thenReturn(List.of());
		relay = newRelay();
		relay.start();
		relay.start();
		assertThat(relay.isRunning()).isTrue();
		relay.stop();
		relay.stop();
		assertThat(relay.isRunning()).isFalse();
	}

}
