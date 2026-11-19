package com.instaklon.moderationservice.review;

import com.instaklon.events.Topics;
import com.instaklon.events.moderation.ModerationVerdict;
import com.instaklon.events.moderation.ReviewItemSeededEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * Takes in the posts that were FLAGGED or REJECTED in the monolith before the queue moved here (ADR-0012). Idempotent: a
 * post that already has a review item (scored here, or seeded before) is left exactly as it is, so a message delivered
 * twice, or a migration run again, changes nothing.
 */
@Component
public class ReviewSeedConsumer {

	private static final Logger log = LoggerFactory.getLogger(ReviewSeedConsumer.class);

	private final ReviewItemRepository items;

	public ReviewSeedConsumer(ReviewItemRepository items) {
		this.items = items;
	}

	@KafkaListener(topics = Topics.REVIEW_ITEM_SEEDED, groupId = "moderation-service")
	@Transactional
	public void onSeeded(ReviewItemSeededEvent event) {
		if (event.verdict() == null || event.verdict() == ModerationVerdict.SAFE || event.postId() == null
				|| event.authorId() == null || event.authorUsername() == null || event.caption() == null
				|| event.createdAtMillis() == null) {
			// Not retried: a message that is wrong now is wrong later. It is logged, not dead-lettered, like the other skips.
			log.warn("review-item-seeded is incomplete or not a review case, ignored: {}", event);
			return;
		}
		int added = items.insertIfAbsent(event.postId(), event.authorId(), event.authorUsername(), event.caption(),
				event.mediaKey(), Instant.ofEpochMilli(event.createdAtMillis()), event.verdict().name(), null);
		if (added == 0) {
			log.debug("post {} already has a review item, seed ignored", event.postId());
		}
	}

}
