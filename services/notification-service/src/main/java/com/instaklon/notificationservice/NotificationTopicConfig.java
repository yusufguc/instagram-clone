package com.instaklon.notificationservice;

import com.instaklon.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * The topics this service consumes and their dead-letter topics. The monolith, which produces the three topics, declares
 * them too with the same settings, so they exist whichever service starts first. The dead-letter topics are this
 * service's alone since the monolith stopped consuming notifications (ADR-0013, step 4).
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

	// Compacted, as the monolith declares it: one message per user, the latest wins.
	@Bean
	public NewTopic userEventsTopic() {
		return TopicBuilder.name(Topics.USER_EVENTS).partitions(1).replicas(1).compact().build();
	}

	@Bean
	public NewTopic userEventsDeadLetterTopic() {
		return TopicBuilder.name(Topics.USER_EVENTS + ".DLT").partitions(1).replicas(1).build();
	}

	// Produced by the monolith's V22 migration, which declares the topic too; one-time copy of the existing notifications.
	@Bean
	public NewTopic notificationImportsTopic() {
		return TopicBuilder.name(Topics.NOTIFICATION_IMPORTS).partitions(1).replicas(1).build();
	}

	@Bean
	public NewTopic notificationImportsDeadLetterTopic() {
		return TopicBuilder.name(Topics.NOTIFICATION_IMPORTS + ".DLT").partitions(1).replicas(1).build();
	}

}
