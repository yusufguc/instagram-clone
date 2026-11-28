package com.instaklon.moderation;

import com.instaklon.events.Topics;
import com.instaklon.outbox.OutboxPublisher;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.events.post.PostUploadedEvent;
import com.instaklon.user.User;
import com.instaklon.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Moderation is asked for through one Kafka message per post. If moderation-service could not finish it (the model
 * was down, the message was dead-lettered) or its answer never arrived, nothing else would ever look at that post
 * again. This asks again for posts that have stayed PENDING for too long, by writing a fresh "post uploaded" event
 * to the outbox together with the bookkeeping that limits how often that can happen. A repeated question is
 * harmless: moderation-service answers it from the stored result, and the verdict is applied only to a post that is
 * still PENDING. Runs on its own daemon thread, like the outbox relay.
 */
@Component
public class PendingPostSweeper implements SmartLifecycle {

	private static final Logger log = LoggerFactory.getLogger(PendingPostSweeper.class);

	private final PostRepository postRepository;
	private final UserRepository userRepository;
	private final OutboxPublisher outbox;
	private final TransactionTemplate transaction;
	private final Duration interval;
	private final Duration staleAfter;
	private final int maxAttempts;
	private final int batchSize;
	private final Duration stopWait;
	private final Counter requeued;
	private ScheduledExecutorService executor;

	public PendingPostSweeper(PostRepository postRepository, UserRepository userRepository, OutboxPublisher outbox,
			PlatformTransactionManager transactionManager,
			@Value("${app.moderation.sweep-interval:PT1M}") Duration interval,
			@Value("${app.moderation.stale-after:PT5M}") Duration staleAfter,
			@Value("${app.moderation.max-attempts:12}") int maxAttempts,
			@Value("${app.moderation.batch-size:100}") int batchSize,
			@Value("${app.outbox.stop-wait:PT3S}") Duration stopWait, MeterRegistry metrics) {
		this.requeued = metrics.counter("instaklon.moderation.requeued");
		this.postRepository = postRepository;
		this.userRepository = userRepository;
		this.outbox = outbox;
		this.transaction = new TransactionTemplate(transactionManager);
		this.interval = interval;
		this.staleAfter = staleAfter;
		this.maxAttempts = maxAttempts;
		this.batchSize = batchSize;
		this.stopWait = stopWait;
	}

	@Override
	public synchronized void start() {
		if (executor != null) {
			return;
		}
		executor = Executors.newSingleThreadScheduledExecutor(task -> {
			Thread thread = new Thread(task, "pending-post-sweeper");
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
			sweep();
		}
		catch (RuntimeException e) {
			log.warn("pending post sweep failed, will retry: {}", e.toString());
		}
	}

	/** One pass; returns how many posts were asked about again. Public so tests can run it. */
	public int sweep() {
		Instant now = Instant.now();
		Integer asked = transaction.execute(status -> {
			List<Post> stale = postRepository.lockStalePending(now.minus(staleAfter), maxAttempts,
					Topics.POST_UPLOADED, batchSize);
			Map<Long, String> usernames = userRepository
					.findAllById(stale.stream().map(Post::getUserId).distinct().toList()).stream()
					.collect(Collectors.toMap(User::getId, User::getUsername));
			for (Post post : stale) {
				post.setModerationRequestedAt(now);
				post.setModerationAttempts(post.getModerationAttempts() + 1);
				outbox.publish(Topics.POST_UPLOADED, post.getId().toString(), new PostUploadedEvent(post.getId(),
						post.getUserId(), post.getMediaKey(), usernames.get(post.getUserId()), post.getCaption(),
						post.getCreatedAt().toEpochMilli(), post.getThumbnailKey()));
				if (post.getModerationAttempts() >= maxAttempts) {
					log.error("post {} is still PENDING after {} repeated moderation requests; this was the last automatic one",
							post.getId(), maxAttempts);
				}
				else {
					log.warn("post {} has been PENDING since {}; asked for moderation again ({}/{})", post.getId(),
							post.getCreatedAt(), post.getModerationAttempts(), maxAttempts);
				}
			}
			requeued.increment(stale.size());
			return stale.size();
		});
		return asked == null ? 0 : asked;
	}

}
