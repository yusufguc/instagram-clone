package com.instaklon.common;

import com.instaklon.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaTopicConfig {

	@Bean
	public NewTopic postUploadedTopic() {
		return TopicBuilder.name(Topics.POST_UPLOADED)
				.partitions(1)
				.replicas(1)
				.build();
	}

	@Bean
	public NewTopic notificationsTopic() {
		return TopicBuilder.name(Topics.NOTIFICATIONS)
				.partitions(1)
				.replicas(1)
				.build();
	}

	// Where records that could not be processed end up (the error handler in libs/outbox sends them to <topic>.DLT).
	// Declared for the topics this service consumes so they exist before the first failure.
	@Bean
	public NewTopic postUploadedDeadLetterTopic() {
		return TopicBuilder.name(Topics.POST_UPLOADED + ".DLT").partitions(1).replicas(1).build();
	}

	@Bean
	public NewTopic notificationsDeadLetterTopic() {
		return TopicBuilder.name(Topics.NOTIFICATIONS + ".DLT").partitions(1).replicas(1).build();
	}

}
