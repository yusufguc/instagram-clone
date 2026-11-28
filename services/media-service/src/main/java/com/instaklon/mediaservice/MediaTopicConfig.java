package com.instaklon.mediaservice;

import com.instaklon.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * The topics this service consumes and their dead-letter topics. The monolith, which produces both topics, declares
 * them too with the same settings, so they exist whichever service starts first. post-uploaded.DLT is shared with
 * moderation-service: the error handler names it after the topic, whichever group failed.
 */
@Configuration
public class MediaTopicConfig {

	// Produced by the monolith, which declares it too; moderation-service reads it as well, in its own group.
	@Bean
	public NewTopic postUploadedTopic() {
		return TopicBuilder.name(Topics.POST_UPLOADED).partitions(1).replicas(1).build();
	}

	@Bean
	public NewTopic postUploadedDeadLetterTopic() {
		return TopicBuilder.name(Topics.POST_UPLOADED + ".DLT").partitions(1).replicas(1).build();
	}

	// Produced by the monolith's V23 migration, which declares the topic too; one-time copy of the existing photos.
	@Bean
	public NewTopic mediaImportsTopic() {
		return TopicBuilder.name(Topics.MEDIA_IMPORTS).partitions(1).replicas(1).build();
	}

	@Bean
	public NewTopic mediaImportsDeadLetterTopic() {
		return TopicBuilder.name(Topics.MEDIA_IMPORTS + ".DLT").partitions(1).replicas(1).build();
	}

}
