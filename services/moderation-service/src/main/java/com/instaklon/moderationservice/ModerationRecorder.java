package com.instaklon.moderationservice;

import com.instaklon.events.Topics;
import com.instaklon.events.moderation.PostModeratedEvent;
import com.instaklon.moderationservice.nsfw.NsfwAssessment;
import com.instaklon.outbox.OutboxPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only writer of moderation_results. Each method is ONE transaction that holds the result and the outbox row
 * for the answer, so they are saved together or not at all: no verdict is stored without being announced, and none
 * is announced that was not stored.
 */
@Component
public class ModerationRecorder {

	private final ModerationResultRepository results;
	private final OutboxPublisher outbox;

	public ModerationRecorder(ModerationResultRepository results, OutboxPublisher outbox) {
		this.results = results;
		this.outbox = outbox;
	}

	/**
	 * Stores the assessment and announces the verdict. If a result for the post is already there (another delivery
	 * got in first) nothing is overwritten and the stored verdict is announced instead.
	 */
	@Transactional
	public ModerationResult record(Long postId, Long authorId, String mediaKey, NsfwAssessment assessment) {
		results.insertIfAbsent(postId, authorId, mediaKey, assessment.score(), assessment.verdict().name());
		return announceStored(postId);
	}

	/** Announces the stored verdict again, without any model call. */
	@Transactional
	public ModerationResult announceStored(Long postId) {
		ModerationResult stored = results.findById(postId).orElseThrow();
		outbox.publish(Topics.POST_MODERATED, postId.toString(),
				new PostModeratedEvent(postId, stored.getVerdict(), stored.getScore()));
		return stored;
	}

}
