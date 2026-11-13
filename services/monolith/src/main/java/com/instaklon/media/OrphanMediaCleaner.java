package com.instaklon.media;

import com.instaklon.post.PostRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * A photo goes to object storage before its post is saved, and storage cannot be rolled back, so a failed save, or a
 * server that dies in between, leaves files that no post points to. This removes them, in two ways.
 *
 * Straight away, when saving a post fails: the files of that upload are deleted, but only after asking the database
 * whether a post does point to them (a commit whose answer was lost may have succeeded, and a real photo must never
 * be deleted); if the database cannot answer, they are left for the periodic pass.
 *
 * Periodically: files older than a grace period that no post points to. Deleting is the dangerous direction, so it
 * refuses to run when it would remove a large share of everything stored (a sign of looking at the wrong database,
 * not of litter), and there is a dry-run mode that only reports. Runs on its own daemon thread, like the other jobs.
 */
@Component
public class OrphanMediaCleaner implements SmartLifecycle {

	private static final Logger log = LoggerFactory.getLogger(OrphanMediaCleaner.class);
	private static final int LOOKUP_BATCH = 500;
	// Below this many files the share is meaningless (a small store may well be mostly litter).
	private static final int GUARD_APPLIES_ABOVE = 50;

	private final MediaService media;
	private final PostRepository posts;
	private final Duration initialDelay;
	private final Duration interval;
	private final Duration grace;
	private final double maxOrphanShare;
	private final boolean dryRun;
	private final Duration stopWait;
	private ScheduledExecutorService executor;

	public OrphanMediaCleaner(MediaService media, PostRepository posts,
			@Value("${app.media.cleanup-initial-delay:PT10M}") Duration initialDelay,
			@Value("${app.media.cleanup-interval:PT6H}") Duration interval,
			@Value("${app.media.orphan-grace:PT24H}") Duration grace,
			@Value("${app.media.max-orphan-share:0.5}") double maxOrphanShare,
			@Value("${app.media.cleanup-dry-run:false}") boolean dryRun,
			@Value("${app.outbox.stop-wait:PT3S}") Duration stopWait) {
		this.media = media;
		this.posts = posts;
		this.initialDelay = initialDelay;
		this.interval = interval;
		this.grace = grace;
		this.maxOrphanShare = maxOrphanShare;
		this.dryRun = dryRun;
		this.stopWait = stopWait;
	}

	/** After a failed save: delete this upload's files unless a post points to them (or the database cannot say). */
	public void discardIfUnreferenced(UploadedMedia uploaded) {
		try {
			if (posts.existsByMediaKey(uploaded.mediaKey())) {
				return;
			}
		}
		catch (RuntimeException e) {
			log.warn("could not check whether a post uses {}; leaving it for the periodic cleanup: {}", uploaded.mediaKey(), e.toString());
			return;
		}
		for (String key : List.of(uploaded.mediaKey(), uploaded.thumbnailKey())) {
			try {
				media.delete(key);
			}
			catch (RuntimeException e) {
				log.warn("could not delete {}; leaving it for the periodic cleanup: {}", key, e.toString());
			}
		}
	}

	/** One periodic pass over everything stored older than the cutoff; returns how many files it deleted. */
	public int clean(Instant cutoff) {
		List<MediaService.StoredObject> all = media.list();
		List<String> old = all.stream().filter(o -> o.lastModified().isBefore(cutoff)).map(MediaService.StoredObject::key).toList();

		Set<String> referenced = new HashSet<>();
		for (int from = 0; from < old.size(); from += LOOKUP_BATCH) {
			List<String> batch = old.subList(from, Math.min(old.size(), from + LOOKUP_BATCH));
			referenced.addAll(posts.findMediaKeysIn(batch));
			referenced.addAll(posts.findThumbnailKeysIn(batch));
		}
		List<String> orphans = new ArrayList<>(old);
		orphans.removeAll(referenced);

		if (orphans.size() > GUARD_APPLIES_ABOVE && orphans.size() > maxOrphanShare * all.size()) {
			log.error("media cleanup refused: {} of {} stored files look unreferenced, more than {}% of all of them; this is more likely"
					+ " the wrong database than litter, so nothing was deleted", orphans.size(), all.size(), Math.round(maxOrphanShare * 100));
			return 0;
		}
		if (dryRun) {
			log.info("media cleanup (dry run): {} of {} stored files are older than {} and unreferenced; nothing deleted",
					orphans.size(), all.size(), grace);
			return 0;
		}
		int deleted = 0;
		for (String key : orphans) {
			try {
				media.delete(key);
				deleted++;
			}
			catch (RuntimeException e) {
				log.warn("could not delete unreferenced {}: {}", key, e.toString());
			}
		}
		if (deleted > 0) {
			log.info("media cleanup deleted {} unreferenced files older than {}", deleted, grace);
		}
		return deleted;
	}

	@Override
	public synchronized void start() {
		if (executor != null) {
			return;
		}
		executor = Executors.newSingleThreadScheduledExecutor(task -> {
			Thread thread = new Thread(task, "media-cleaner");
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
			clean(Instant.now().minus(grace));
		}
		catch (RuntimeException e) {
			log.warn("media cleanup failed, will retry: {}", e.toString());
		}
	}

}
