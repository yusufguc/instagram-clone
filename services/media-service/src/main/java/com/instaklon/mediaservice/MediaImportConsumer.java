package com.instaklon.mediaservice;

import com.instaklon.events.Topics;
import com.instaklon.events.media.MediaImportedEvent;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Step 2 of ADR-0014: takes in the photos the monolith had already stored. Same statement as for a new post
 * ({@link OwnershipRepository#record}), so a photo seen on both topics, in either order, or twice, is one row.
 * A message that cannot be stored (for example one without an owner) fails and is dead-lettered by the shared error
 * handler: an import is complete or it is a defect.
 */
@Component
public class MediaImportConsumer {

	private final OwnershipRepository ownership;
	private final MeterRegistry metrics;

	public MediaImportConsumer(OwnershipRepository ownership, MeterRegistry metrics) {
		this.ownership = ownership;
		this.metrics = metrics;
	}

	@KafkaListener(topics = Topics.MEDIA_IMPORTS, groupId = "media-service")
	public void onMediaImported(MediaImportedEvent event) {
		ownership.record(event.mediaKey(), event.thumbnailKey(), event.ownerUserId(), event.postId(), event.createdAtMillis());
		metrics.counter("instaklon.media.recorded", "source", "media-imports").increment();
	}

}
