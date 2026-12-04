package com.instaklon.moderationservice;

import com.instaklon.events.Topics;
import com.instaklon.events.post.PostUploadedEvent;
import com.instaklon.moderationservice.nsfw.NsfwAssessment;
import com.instaklon.moderationservice.nsfw.NsfwChecker;
import com.instaklon.moderationservice.storage.MediaStorage;
import com.instaklon.moderationservice.storage.MediaUnavailableException;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Answers "this post was uploaded" with "this is its verdict".
 *
 * Delivery is at least once and core-service's sweeper asks again for posts whose answer it never saw, so the same
 * question arrives more than once: a post that already has a result is answered from it, with no second model call.
 *
 * Two kinds of failure, treated differently:
 * <ul>
 * <li>media-service cannot be reached (down, too slow, circuit open): the message is skipped and finishes normally, with
 * a warning and the counter instaklon.moderation.skipped{reason=media_unavailable}. It is not retried and not
 * dead-lettered: retrying would only hold the listener thread while media is down, and core-service's sweeper asks again
 * after five minutes (ADR-0014).</li>
 * <li>Everything else is not caught, and neither are the model's failures: a photo media-service says does not exist,
 * a model error. The error handler (libs/outbox) retries and then dead-letters the message, and core-service's sweeper
 * asks again later.</li>
 * </ul>
 */
@Component
public class PostUploadedConsumer {

	private static final Logger log = LoggerFactory.getLogger(PostUploadedConsumer.class);

	private final ModerationResultRepository results;
	private final ModerationRecorder recorder;
	private final MediaStorage storage;
	private final NsfwChecker checker;
	private final MeterRegistry metrics;

	public PostUploadedConsumer(ModerationResultRepository results, ModerationRecorder recorder, MediaStorage storage,
			NsfwChecker checker, MeterRegistry metrics) {
		this.results = results;
		this.recorder = recorder;
		this.storage = storage;
		this.checker = checker;
		this.metrics = metrics;
	}

	@KafkaListener(topics = Topics.POST_UPLOADED, groupId = "moderation-service")
	public void onPostUploaded(PostUploadedEvent event) {
		if (event.postId() == null) {
			log.warn("post-uploaded without a postId, ignored");
			metrics.counter("instaklon.moderation.skipped", "reason", "no_post_id").increment();
			return;
		}

		if (results.existsById(event.postId())) {
			announceAgain(event);
			return;
		}

		// Written before PR 2, when the event carried only the post id. If the post is still PENDING core-service's
		// sweeper publishes it again with every field; this message is not an error, so it is not dead-lettered.
		if (event.mediaKey() == null) {
			log.warn("post-uploaded for post {} has no mediaKey (old message), skipped", event.postId());
			metrics.counter("instaklon.moderation.skipped", "reason", "no_media_key").increment();
			return;
		}

		// The review queue shows these; a question without them predates ADR-0012. If the post is still PENDING the
		// sweeper asks again with every field, so it is skipped like one without a media key and not dead-lettered.
		if (event.authorUsername() == null || event.caption() == null || event.createdAtMillis() == null) {
			log.warn("post-uploaded for post {} lacks the display fields (old message), skipped", event.postId());
			metrics.counter("instaklon.moderation.skipped", "reason", "no_display_data").increment();
			return;
		}

		byte[] image;
		try {
			image = storage.download(event.mediaKey());
		}
		catch (MediaUnavailableException e) {
			log.warn("media unavailable, skipped post {} (the sweeper asks again): {}", event.postId(), e.getMessage());
			metrics.counter("instaklon.moderation.skipped", "reason", "media_unavailable").increment();
			return;
		}
		NsfwAssessment assessment = timedCheck(image);

		ModerationResult stored = recorder.record(event, assessment);
		metrics.counter("instaklon.moderation.scored", "verdict", stored.getVerdict().name()).increment();
	}

	private void announceAgain(PostUploadedEvent event) {
		Long postId = event.postId();
		recorder.announceStored(event);
		metrics.counter("instaklon.moderation.repeated").increment();
		log.debug("post {} already has a result, announced again without a model call", postId);
	}

	private NsfwAssessment timedCheck(byte[] image) {
		Timer.Sample sample = Timer.start(metrics);
		String outcome = "error";
		try {
			NsfwAssessment assessment = checker.check(image);
			outcome = "success";
			return assessment;
		}
		finally {
			sample.stop(Timer.builder("instaklon.moderation.model.call")
					.description("Calls to the NSFW model service and how long they took")
					.tag("outcome", outcome).register(metrics));
		}
	}

}
