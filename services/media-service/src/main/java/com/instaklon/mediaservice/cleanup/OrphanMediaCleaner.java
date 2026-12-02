package com.instaklon.mediaservice.cleanup;

import com.instaklon.mediaservice.cleanup.MediaCleanupRepository.Row;
import com.instaklon.mediaservice.storage.MediaStorage;
import com.instaklon.mediaservice.storage.MediaStorage.Listed;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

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
 * An upload that is never posted is normal (ADR-0014 step 6): the browser sends the photo first and creates the post
 * after, and may stop in between. This removes such photos, their thumbnails and their rows, once they are older than a
 * grace period and were never claimed. A claimed photo (CheckOwner passed: somebody created or tried to create a post with
 * it) is never cleaned up automatically: its post_id arrives by event, and a consumer outage longer than the grace must not
 * delete the photos of published posts. The cost is a photo whose post was never saved staying for good (rare; the frontend
 * retries with the same key). Deleting is the dangerous direction, so it refuses to run when it would remove a large share of
 * everything stored (a sign of looking at the wrong database, not of litter), and there is a dry-run mode that only
 * reports. Runs on its own daemon thread, like the other jobs.
 *
 * With cutoff = now - grace, one pass works with three sets:
 * <ul>
 * <li>Referenced keys: photo and thumbnail of every row that has a post, or was ever claimed (CheckOwner), or was created
 * at or after the cutoff.</li>
 * <li>Orphan rows: no post, never claimed, created before the cutoff.</li>
 * <li>Orphan files: stored objects written before the cutoff whose key is not referenced; this covers the objects of
 * orphan rows and objects that have no row at all.</li>
 * </ul>
 */
@Component
public class OrphanMediaCleaner implements SmartLifecycle {

	private static final Logger log = LoggerFactory.getLogger(OrphanMediaCleaner.class);
	private static final int LOOKUP_BATCH = 500;
	// Below this many files the share is meaningless (a small store may well be mostly litter).
	private static final int GUARD_APPLIES_ABOVE = 50;

	private final MediaStorage storage;
	private final MediaCleanupRepository rows;
	private final TransactionTemplate transaction;
	private final MeterRegistry metrics;
	private final Duration initialDelay;
	private final Duration interval;
	private final Duration grace;
	private final double maxOrphanShare;
	private final boolean dryRun;
	private final Duration stopWait;
	private ScheduledExecutorService executor;

	public OrphanMediaCleaner(MediaStorage storage, MediaCleanupRepository rows, TransactionTemplate transaction,
			MeterRegistry metrics,
			@Value("${instaklon.media.cleanup.initial-delay:PT10M}") Duration initialDelay,
			@Value("${instaklon.media.cleanup.interval:PT6H}") Duration interval,
			@Value("${instaklon.media.cleanup.orphan-grace:PT24H}") Duration grace,
			@Value("${instaklon.media.cleanup.max-orphan-share:0.5}") double maxOrphanShare,
			@Value("${instaklon.media.cleanup.dry-run:false}") boolean dryRun,
			@Value("${instaklon.media.cleanup.stop-wait:PT3S}") Duration stopWait) {
		this.storage = storage;
		this.rows = rows;
		this.transaction = transaction;
		this.metrics = metrics;
		this.initialDelay = initialDelay;
		this.interval = interval;
		this.grace = grace;
		this.maxOrphanShare = maxOrphanShare;
		this.dryRun = dryRun;
		this.stopWait = stopWait;
	}

	/** One pass over everything older than the cutoff; returns how many files and rows it deleted together. */
	public int clean(Instant cutoff) {
		List<Listed> all = storage.list();
		List<String> old = all.stream().filter(o -> o.lastModified().isBefore(cutoff)).map(Listed::key).toList();

		Set<String> referenced = new HashSet<>();
		for (int from = 0; from < old.size(); from += LOOKUP_BATCH) {
			referenced.addAll(rows.referencedAmong(old.subList(from, Math.min(old.size(), from + LOOKUP_BATCH)), cutoff));
		}
		List<String> orphanFiles = new ArrayList<>(old);
		orphanFiles.removeAll(referenced);
		List<Row> orphanRows = rows.orphanRows(cutoff);

		if (orphanFiles.size() > GUARD_APPLIES_ABOVE && orphanFiles.size() > maxOrphanShare * all.size()) {
			metrics.counter("instaklon.media.cleanup.refused").increment();
			log.error("media cleanup refused: {} of {} stored files look unreferenced, more than {}% of all of them; this is more likely"
					+ " the wrong database than litter, so nothing was deleted", orphanFiles.size(), all.size(), Math.round(maxOrphanShare * 100));
			return 0;
		}
		if (dryRun) {
			log.info("media cleanup (dry run): {} of {} stored files are older than {} and unreferenced, {} rows have no post and were"
					+ " never claimed; nothing deleted", orphanFiles.size(), all.size(), grace, orphanRows.size());
			return 0;
		}

		Set<String> stored = new HashSet<>(all.stream().map(Listed::key).toList());
		Set<String> gone = new HashSet<>();
		int deletedFiles = 0;
		int deletedRows = 0;
		for (Row row : orphanRows) {
			List<String> keys = row.thumbnailKey() == null || row.thumbnailKey().isEmpty() ? List.of(row.mediaKey())
					: List.of(row.mediaKey(), row.thumbnailKey());
			try {
				// The row is deleted first, inside a transaction, and stays locked while its objects go: a row posted or
				// claimed since the scan survives (nothing deleted at all), a claim that comes meanwhile waits and finds
				// no row, and an object that cannot be deleted rolls the row back so the next pass retries.
				Boolean deleted = transaction.execute(status -> {
					if (!rows.deleteIfStillOrphan(row.mediaKey())) {
						return false;
					}
					keys.forEach(storage::delete);
					return true;
				});
				if (Boolean.TRUE.equals(deleted)) {
					deletedRows++;
					for (String key : keys) {
						gone.add(key);
						if (stored.contains(key)) {
							deletedFiles++;
						}
					}
				}
			}
			catch (RuntimeException e) {
				log.warn("could not delete unclaimed {}, its row is kept for the next pass: {}", row.mediaKey(), e.toString());
			}
		}
		for (String key : orphanFiles) {
			if (gone.contains(key)) {
				continue;
			}
			try {
				storage.delete(key);
				deletedFiles++;
			}
			catch (RuntimeException e) {
				log.warn("could not delete unreferenced {}: {}", key, e.toString());
			}
		}
		metrics.counter("instaklon.media.cleanup.deleted", "kind", "file").increment(deletedFiles);
		metrics.counter("instaklon.media.cleanup.deleted", "kind", "row").increment(deletedRows);
		if (deletedFiles > 0 || deletedRows > 0) {
			log.info("media cleanup deleted {} unreferenced files and {} rows older than {}", deletedFiles, deletedRows, grace);
		}
		return deletedFiles + deletedRows;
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
