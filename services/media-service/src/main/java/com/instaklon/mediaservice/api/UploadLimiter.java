package com.instaklon.mediaservice.api;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * At most {@code instaklon.media.upload.max-concurrent} uploads run at once; the others wait up to
 * {@code instaklon.media.upload.wait}. An upload holds its whole file, the storage client's part buffers and a decode in
 * the heap, so what bounds the heap is how many of them run together, not how many the container accepts.
 */
@Component
class UploadLimiter {

	private final Semaphore permits;
	private final Duration wait;

	UploadLimiter(@Value("${instaklon.media.upload.max-concurrent}") int maxConcurrent,
			@Value("${instaklon.media.upload.wait}") Duration wait) {
		this.permits = new Semaphore(maxConcurrent, true);
		this.wait = wait;
	}

	/** @return whether a permit was obtained; the caller must then {@link #release()} it. An interrupted wait counts as busy. */
	boolean tryAcquire() {
		try {
			return permits.tryAcquire(wait.toNanos(), TimeUnit.NANOSECONDS);
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	void release() {
		permits.release();
	}

}
