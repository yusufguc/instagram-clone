package com.instaklon.moderationservice;

import com.instaklon.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/** Topics this service produces to, and the dead-letter topics of the ones it consumes. */
@Configuration
public class ModerationTopicConfig {

	@Bean
	public NewTopic postModeratedTopic() {
		return TopicBuilder.name(Topics.POST_MODERATED).partitions(1).replicas(1).build();
	}

	// post-reviewed is consumed by core-service, which declares its dead-letter topic; review-item-seeded is produced by the
	// core-service's V20 migration and consumed here (ADR-0012). Each is declared on both sides so it exists whichever starts first.
	@Bean
	public NewTopic postReviewedTopic() {
		return TopicBuilder.name(Topics.POST_REVIEWED).partitions(1).replicas(1).build();
	}

	@Bean
	public NewTopic reviewItemSeededTopic() {
		return TopicBuilder.name(Topics.REVIEW_ITEM_SEEDED).partitions(1).replicas(1).build();
	}

	@Bean
	public NewTopic reviewItemSeededDeadLetterTopic() {
		return TopicBuilder.name(Topics.REVIEW_ITEM_SEEDED + ".DLT").partitions(1).replicas(1).build();
	}

	@Bean
	public NewTopic postUploadedDeadLetterTopic() {
		return TopicBuilder.name(Topics.POST_UPLOADED + ".DLT").partitions(1).replicas(1).build();
	}

}
