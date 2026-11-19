package com.instaklon.notificationservice;

import com.instaklon.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * The topic this service consumes and its dead-letter topic. The monolith declares the same two with the same settings;
 * declared on both sides so they exist whichever service starts first.
 */
@Configuration
public class NotificationTopicConfig {

	@Bean
	public NewTopic notificationsTopic() {
		return TopicBuilder.name(Topics.NOTIFICATIONS).partitions(1).replicas(1).build();
	}

	@Bean
	public NewTopic notificationsDeadLetterTopic() {
		return TopicBuilder.name(Topics.NOTIFICATIONS + ".DLT").partitions(1).replicas(1).build();
	}

}
