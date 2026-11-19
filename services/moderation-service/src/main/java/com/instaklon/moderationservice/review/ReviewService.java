package com.instaklon.moderationservice.review;

import com.instaklon.events.Topics;
import com.instaklon.events.moderation.PostReviewedEvent;
import com.instaklon.events.moderation.ReviewDecision;
import com.instaklon.moderationservice.storage.MediaStorage;
import com.instaklon.outbox.OutboxPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * The admin review queue. This service decides whether a decision is allowed, against its own state, and records it with
 * the event that tells the monolith, in one transaction. The monolith alone changes posts.status and notifies the author
 * (ADR-0012), so a decision made here reaches users a moment later, over Kafka.
 */
@Service
public class ReviewService {

	// Same bounds as the monolith's list endpoints had.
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

	private List<ReviewItemResponse> respond(List<ReviewItem> found) {
		return found.stream()
				.map(item -> ReviewItemResponse.of(item, item.getMediaKey() == null ? null : storage.presignedUrl(item.getMediaKey())))
				.toList();
	}

}
