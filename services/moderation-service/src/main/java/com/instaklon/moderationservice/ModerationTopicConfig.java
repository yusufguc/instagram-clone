package com.instaklon.moderationservice;

import com.instaklon.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/** Topics this service produces to, and the dead-letter topic of the one it consumes. */
@Configuration
public class ModerationTopicConfig {

	@Bean
	public NewTopic postModeratedTopic() {
		return TopicBuilder.name(Topics.POST_MODERATED).partitions(1).replicas(1).build();
	}

	@Bean
	public NewTopic postUploadedDeadLetterTopic() {
		return TopicBuilder.name(Topics.POST_UPLOADED + ".DLT").partitions(1).replicas(1).build();
	}

}
