package com.instaklon.engagement;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * The Discover ranking is a copy, kept in Redis, of the likes table. The copy goes wrong when Redis loses its data
 * (nothing persists it) or when likes are made while Redis is down (the like still goes through, the score is
 * skipped). This rebuilds it from the likes themselves, once at start and then now and then. Runs on its own daemon
 * thread, started and stopped with the application, like the other background jobs.
 */
@Component
public class TrendingReconciler implements SmartLifecycle {

	private static final Logger log = LoggerFactory.getLogger(TrendingReconciler.class);

	private final LikeRepository likeRepository;
	private final TrendingService trendingService;
	private final Duration initialDelay;
	private final Duration interval;
	private final Duration stopWait;
	private ScheduledExecutorService executor;

	public TrendingReconciler(LikeRepository likeRepository, TrendingService trendingService,
			@Value("${app.trending.reconcile-initial-delay:PT0S}") Duration initialDelay,
			@Value("${app.trending.reconcile-interval:PT10M}") Duration interval,
			@Value("${app.outbox.stop-wait:PT3S}") Duration stopWait) {
		this.likeRepository = likeRepository;
		this.trendingService = trendingService;
		this.initialDelay = initialDelay;
		this.interval = interval;
		this.stopWait = stopWait;
	}

	@Override
	public synchronized void start() {
		if (executor != null) {
			return;
		}
		executor = Executors.newSingleThreadScheduledExecutor(task -> {
			Thread thread = new Thread(task, "trending-reconciler");
			thread.setDaemon(true);
			return thread;
		});
		executor.scheduleWithFixedDelay(this::run, initialDelay.toMillis(), interval.toMillis(), TimeUnit.MILLISECONDS);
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
			int ranked = reconcile();
			log.info("trending ranking rebuilt from the likes table: {} posts", ranked);
		}
		catch (RuntimeException e) {
			log.warn("trending reconcile failed, will retry: {}", e.toString());
		}
	}

	/** One pass; returns how many posts have likes. Public so tests can run it. */
	public int reconcile() {
		Map<Long, Long> likesPerPost = likeRepository.countAllByPost().stream()
				.collect(Collectors.toMap(PostCount::getPostId, PostCount::getTotal));
		trendingService.replaceAll(likesPerPost);
		return likesPerPost.size();
	}

}
