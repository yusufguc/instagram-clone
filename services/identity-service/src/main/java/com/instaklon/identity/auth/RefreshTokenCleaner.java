package com.instaklon.identity.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Every refresh leaves one row behind, so without this the table only grows. Removes tokens that can no longer
 * matter: expired a while ago (which includes the ones logged out), or rotated so long ago that nothing can still
 * be retrying with them. Runs on its own daemon thread, started and stopped with the application, and stopping
 * does not wait for a run stuck on an unreachable database (same reasoning as the outbox relay).
 */
@Component
public class RefreshTokenCleaner implements SmartLifecycle {

	private static final Logger log = LoggerFactory.getLogger(RefreshTokenCleaner.class);

	private final RefreshTokenRepository refreshTokens;
	private final TransactionTemplate transaction;
	private final Duration interval;
	private final Duration keep;
	private final Duration stopWait;
	private ScheduledExecutorService executor;

	public RefreshTokenCleaner(RefreshTokenRepository refreshTokens, PlatformTransactionManager transactionManager,
			@Value("${app.auth.refresh-cleanup-interval:PT1H}") Duration interval,
			@Value("${app.auth.refresh-keep-after:P1D}") Duration keep,
			@Value("${app.outbox.stop-wait:PT3S}") Duration stopWait) {
		this.refreshTokens = refreshTokens;
		this.transaction = new TransactionTemplate(transactionManager);
		this.interval = interval;
		this.keep = keep;
		this.stopWait = stopWait;
	}

	@Override
	public synchronized void start() {
		if (executor != null) {
			return;
		}
		executor = Executors.newSingleThreadScheduledExecutor(task -> {
			Thread thread = new Thread(task, "refresh-token-cleaner");
			thread.setDaemon(true);
			return thread;
		});
		executor.scheduleWithFixedDelay(this::run, interval.toMillis(), interval.toMillis(), TimeUnit.MILLISECONDS);
	}

	@Override
	public void stop() {
		ScheduledExecutorService stopped;
		synchronized (this) {
			stopped = executor;
			executor = null;
		}
		if (stopped == null) {
			return;
		}
		stopped.shutdownNow();
		try {
			stopped.awaitTermination(stopWait.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	@Override
	public synchronized boolean isRunning() {
		return executor != null;
	}

	private void run() {
		try {
			cleanup();
		}
		catch (RuntimeException e) {
			log.warn("refresh token cleanup failed, will retry: {}", e.toString());
		}
	}

	/** One pass; public so tests can run it. */
	public int cleanup() {
		Instant before = Instant.now().minus(keep);
		Integer removed = transaction.execute(status -> refreshTokens.deleteStale(before));
		if (removed != null && removed > 0) {
			log.info("removed {} stale refresh tokens", removed);
		}
		return removed == null ? 0 : removed;
	}

}
