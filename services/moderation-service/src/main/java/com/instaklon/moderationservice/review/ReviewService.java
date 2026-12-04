package com.instaklon.moderationservice.review;

import com.instaklon.events.Topics;
import com.instaklon.events.moderation.PostReviewedEvent;
import com.instaklon.events.moderation.ReviewDecision;
import com.instaklon.moderationservice.storage.MediaStorage;
import com.instaklon.moderationservice.storage.MediaUnavailableException;
import com.instaklon.outbox.OutboxPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The admin review queue. This service decides whether a decision is allowed, against its own state, and records it with
 * the event that tells core-service, in one transaction. core-service alone changes posts.status and notifies the author
 * (ADR-0012), so a decision made here reaches users a moment later, over Kafka.
 */
@Service
public class ReviewService {

	private static final Logger log = LoggerFactory.getLogger(ReviewService.class);

	// Same bounds as core-service's list endpoints had.
	static final int MAX_LIMIT = 100;

	private final ReviewItemRepository items;
	private final ReviewDecisionRepository decisions;
	private final OutboxPublisher outbox;
	private final MediaStorage storage;

	public ReviewService(ReviewItemRepository items, ReviewDecisionRepository decisions, OutboxPublisher outbox,
			MediaStorage storage) {
		this.items = items;
		this.decisions = decisions;
		this.outbox = outbox;
		this.storage = storage;
	}

	public List<ReviewItemResponse> flagged(int limit) {
		return respond(items.findByStatusOrderByPostCreatedAtAscPostIdAsc(ReviewItem.Status.FLAGGED, page(limit)));
	}

	public List<ReviewItemResponse> rejected(int limit, Long before) {
		return respond(items.findByStatusAndPostIdLessThanOrderByPostIdDesc(ReviewItem.Status.REJECTED,
				before == null ? Long.MAX_VALUE : before, page(limit)));
	}

	public FlaggedCountResponse countFlagged() {
		return new FlaggedCountResponse(items.countByStatus(ReviewItem.Status.FLAGGED));
	}

	@Transactional
	public void approve(Long postId, Long adminId) {
		decide(postId, adminId, ReviewItem.Status.FLAGGED, ReviewItem.Status.PUBLISHED, ReviewDecision.APPROVED);
	}

	@Transactional
	public void reject(Long postId, Long adminId) {
		decide(postId, adminId, ReviewItem.Status.FLAGGED, ReviewItem.Status.REJECTED, ReviewDecision.REJECTED);
	}

	/** Undoes a rejection, the model's or an admin's. */
	@Transactional
	public void restore(Long postId, Long adminId) {
		decide(postId, adminId, ReviewItem.Status.REJECTED, ReviewItem.Status.PUBLISHED, ReviewDecision.RESTORED);
	}

	private void decide(Long postId, Long adminId, ReviewItem.Status from, ReviewItem.Status to, ReviewDecision decision) {
		if (!items.existsById(postId)) {
			throw new ReviewNotFoundException("post not found: " + postId);
		}
		// Only the caller whose update actually changed the row goes on; a concurrent second decision gets 0 rows.
		if (items.transition(postId, from, to) == 0) {
			throw new ReviewConflictException("post is not " + from.name().toLowerCase() + ": " + postId);
		}
		decisions.save(new ReviewDecisionRecord(postId, adminId, decision));
		// In the same transaction as the decision: a decision is never recorded without being announced, or the reverse.
		outbox.publish(Topics.POST_REVIEWED, postId.toString(),
				new PostReviewedEvent(postId, decision, adminId, Instant.now().toEpochMilli()));
	}

	private static PageRequest page(int limit) {
		return PageRequest.of(0, Math.max(1, Math.min(limit, MAX_LIMIT)));
	}

	/** One call to media-service for the whole page. Without its answer the page is still returned, just without images. */
	private List<ReviewItemResponse> respond(List<ReviewItem> found) {
		Map<String, String> urls = signedUrls(found);
		return found.stream()
				.map(item -> ReviewItemResponse.of(item, item.getMediaKey() == null ? null : urls.get(item.getMediaKey())))
				.toList();
	}

	private Map<String, String> signedUrls(List<ReviewItem> found) {
		List<String> keys = found.stream().map(ReviewItem::getMediaKey).filter(Objects::nonNull).toList();
		try {
			return storage.presignedUrls(keys);
		}
		catch (MediaUnavailableException e) {
			log.warn("media unavailable, the review queue goes without images: {}", e.getMessage());
			return Map.of();
		}
	}

}
