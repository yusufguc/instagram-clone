package com.instaklon.moderation;

import com.instaklon.events.Topics;
import com.instaklon.events.moderation.ModerationVerdict;
import com.instaklon.events.moderation.PostModeratedEvent;
import com.instaklon.events.notification.NotificationEvent;
import com.instaklon.events.notification.NotificationType;
import com.instaklon.notification.NotificationPublisher;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Applies the verdict moderation-service reached (ADR-0007). core-service no longer looks at images: it only moves
 * the post out of PENDING and tells the author when the post was rejected.
 *
 * The status change, the notification (through the outbox) are one transaction. The change is conditional on the
 * post still being PENDING, which makes the whole thing idempotent: a verdict delivered twice, repeated because the
 * sweeper asked again, or arriving after an admin has already decided, changes nothing and notifies nobody.
 */
@Component
public class PostModeratedConsumer {

	private static final Logger log = LoggerFactory.getLogger(PostModeratedConsumer.class);

	private final PostRepository postRepository;
	private final NotificationPublisher notificationPublisher;
	private final MeterRegistry metrics;

	public PostModeratedConsumer(PostRepository postRepository, NotificationPublisher notificationPublisher,
			MeterRegistry metrics) {
		this.postRepository = postRepository;
		this.notificationPublisher = notificationPublisher;
		this.metrics = metrics;
	}

	@KafkaListener(topics = Topics.POST_MODERATED)
	@Transactional
	public void onPostModerated(PostModeratedEvent event) {
		int changed = postRepository.transition(event.postId(), PostStatus.PENDING, statusFor(event.verdict()));
		if (changed == 0) {
			log.debug("post {} is not PENDING (already decided, decided by an admin, or unknown): verdict {} ignored",
					event.postId(), event.verdict());
			return;
		}

		// Counted once the change is committed, so a rolled-back and redelivered verdict is not counted twice.
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				metrics.counter("instaklon.moderation.verdicts", "verdict", event.verdict().name()).increment();
			}
		});

		// User story 7: only a hard rejection notifies the author. PUBLISHED is the expected, silent outcome, and
		// FLAGGED awaits admin review first.
		if (event.verdict() == ModerationVerdict.REJECTED) {
			Post post = postRepository.findById(event.postId()).orElseThrow();
			notificationPublisher.publish(
					new NotificationEvent(NotificationType.POST_REJECTED, post.getUserId(), null, post.getId()));
		}
	}

	private static PostStatus statusFor(ModerationVerdict verdict) {
		return switch (verdict) {
			case SAFE -> PostStatus.PUBLISHED;
			case FLAGGED -> PostStatus.FLAGGED;
			case REJECTED -> PostStatus.REJECTED;
		};
	}

}
