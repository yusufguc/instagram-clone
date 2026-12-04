package com.instaklon.moderation;

import com.instaklon.events.Topics;
import com.instaklon.events.moderation.PostReviewedEvent;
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

import java.util.List;
import java.util.Optional;

/**
 * Applies an admin's decision, which moderation-service made and announced (ADR-0012). The admin queue no longer lives
 * here, but this service still owns {@code posts.status} and the notification to the author, so it is the only one that
 * writes them.
 *
 * Like the verdict consumer, the status change and the notification are one transaction, and the change is conditional
 * on the states the decision starts from, so a decision delivered twice or out of date changes and notifies nobody. A decision
 * is never held back for a verdict that has not arrived: it is applied to a PENDING post at once.
 */
@Component
public class PostReviewedConsumer {

	private static final Logger log = LoggerFactory.getLogger(PostReviewedConsumer.class);

	private final PostRepository postRepository;
	private final NotificationPublisher notificationPublisher;
	private final MeterRegistry metrics;

	public PostReviewedConsumer(PostRepository postRepository, NotificationPublisher notificationPublisher,
			MeterRegistry metrics) {
		this.postRepository = postRepository;
		this.notificationPublisher = notificationPublisher;
		this.metrics = metrics;
	}

	@KafkaListener(topics = Topics.POST_REVIEWED)
	@Transactional
	public void onPostReviewed(PostReviewedEvent event) {
		// The decision is authoritative and implies the verdict: it was made on moderation-service's review item, which
		// exists before this service has consumed post-moderated, so PENDING is a valid state to start from. The late
		// verdict then finds the post no longer PENDING and changes nothing (PostModeratedConsumer).
		List<PostStatus> from = switch (event.decision()) {
			case APPROVED, REJECTED -> List.of(PostStatus.PENDING, PostStatus.FLAGGED);
			case RESTORED -> List.of(PostStatus.PENDING, PostStatus.REJECTED);
		};
		PostStatus to = switch (event.decision()) {
			case APPROVED, RESTORED -> PostStatus.PUBLISHED;
			case REJECTED -> PostStatus.REJECTED;
		};

		if (postRepository.transitionFromAny(event.postId(), from, to) == 0) {
			Optional<Post> post = postRepository.findById(event.postId());
			if (post.isEmpty()) {
				log.info("post {} no longer exists: decision {} ignored", event.postId(), event.decision());
			}
			else {
				log.debug("post {} is {}, not one of {}: decision {} ignored (repeated or out of date)", event.postId(),
						post.get().getStatus(), from, event.decision());
			}
			return;
		}

		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				metrics.counter("instaklon.moderation.reviews", "decision", event.decision().name()).increment();
			}
		});

		// Approving publishes, which is the expected outcome (as with a post that passes the check): no notification.
		NotificationType type = switch (event.decision()) {
			case APPROVED -> null;
			case REJECTED -> NotificationType.POST_REJECTED;
			case RESTORED -> NotificationType.POST_RESTORED;
		};
		if (type != null) {
			Post post = postRepository.findById(event.postId()).orElseThrow();
			notificationPublisher.publish(new NotificationEvent(type, post.getUserId(), null, post.getId()));
		}
	}

}
