package com.instaklon.moderationservice;

import com.instaklon.events.Topics;
import com.instaklon.events.moderation.ModerationVerdict;
import com.instaklon.events.moderation.PostModeratedEvent;
import com.instaklon.events.post.PostUploadedEvent;
import com.instaklon.moderationservice.nsfw.NsfwAssessment;
import com.instaklon.moderationservice.review.ReviewItemRepository;
import com.instaklon.outbox.OutboxPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * The only writer of moderation_results, and (with the review service and the seed consumer) of review_items. Each
 * method is ONE transaction that holds the result, the review item for a post that needs a human and the outbox row
 * for the answer, so they are saved together or not at all: no verdict is stored without being announced, none is
 * announced that was not stored, and no FLAGGED post is announced without an item in the queue.
 */
@Component
public class ModerationRecorder {

	private final ModerationResultRepository results;
	private final ReviewItemRepository reviewItems;
	private final OutboxPublisher outbox;

	public ModerationRecorder(ModerationResultRepository results, ReviewItemRepository reviewItems, OutboxPublisher outbox) {
		this.results = results;
		this.reviewItems = reviewItems;
		this.outbox = outbox;
	}

	/**
	 * Stores the assessment and announces the verdict. If a result for the post is already there (another delivery
	 * got in first) nothing is overwritten and the stored verdict is announced instead.
	 */
	@Transactional
	public ModerationResult record(PostUploadedEvent question, NsfwAssessment assessment) {
		results.insertIfAbsent(question.postId(), question.authorId(), question.mediaKey(), assessment.score(),
				assessment.verdict().name());
		return announceStored(question);
	}

	/**
	 * Announces the stored verdict again, without any model call. A FLAGGED or REJECTED post gets its review item here
	 * too if it has none yet (a result from before the queue existed), using what the question carries.
	 */
	@Transactional
	public ModerationResult announceStored(PostUploadedEvent question) {
		ModerationResult stored = results.findById(question.postId()).orElseThrow();
		if (stored.getVerdict() != ModerationVerdict.SAFE && question.authorId() != null && question.authorUsername() != null && question.caption() != null
				&& question.createdAtMillis() != null) {
			reviewItems.insertIfAbsent(question.postId(), question.authorId(), question.authorUsername(), question.caption(),
					question.mediaKey(), Instant.ofEpochMilli(question.createdAtMillis()), stored.getVerdict().name(),
					stored.getScore());
		}
		outbox.publish(Topics.POST_MODERATED, question.postId().toString(),
				new PostModeratedEvent(question.postId(), stored.getVerdict(), stored.getScore()));
		return stored;
	}

}
