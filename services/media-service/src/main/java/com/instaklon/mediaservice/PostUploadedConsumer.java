package com.instaklon.mediaservice;

import com.instaklon.events.Topics;
import com.instaklon.events.post.PostUploadedEvent;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Step 2 of ADR-0014: every new post tells this service who owns its photo and which post uses it. core-service's
 * sweeper sends the same post again when moderation is slow; that is the same row, so it is harmless.
 *
 * A message without {@code mediaKey}, {@code postId} or {@code authorId} (written before the event carried them) cannot
 * be recorded. It is not an error, so it is skipped and counted, not dead-lettered: the {@code media-imports} copy
 * covers every post that existed when it ran, and the sweeper re-sends any post that is still pending.
 */
@Component
public class PostUploadedConsumer {

	private static final Logger log = LoggerFactory.getLogger(PostUploadedConsumer.class);

	private final OwnershipRepository ownership;
	private final MeterRegistry metrics;

	public PostUploadedConsumer(OwnershipRepository ownership, MeterRegistry metrics) {
		this.ownership = ownership;
		this.metrics = metrics;
	}

	@KafkaListener(topics = Topics.POST_UPLOADED, groupId = "media-service")
	public void onPostUploaded(PostUploadedEvent event) {
		if (event.mediaKey() == null || event.postId() == null || event.authorId() == null) {
			log.warn("post-uploaded for post {} lacks mediaKey, postId or authorId (old message), skipped", event.postId());
			metrics.counter("instaklon.media.skipped", "reason", "incomplete_post_uploaded").increment();
			return;
		}
		ownership.record(event.mediaKey(), event.thumbnailKey(), event.authorId(), event.postId(), event.createdAtMillis());
		metrics.counter("instaklon.media.recorded", "source", "post-uploaded").increment();
	}

}
