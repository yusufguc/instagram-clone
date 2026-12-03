package com.instaklon.common;

import com.instaklon.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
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

	// Produced here (NotificationPublisher, through the outbox) and consumed by notification-service, which also declares
	// the topic and its dead-letter topic (identical settings). The monolith no longer reads it (ADR-0013, step 4).
	@Bean
	public NewTopic notificationsTopic() {
		return TopicBuilder.name(Topics.NOTIFICATIONS)
				.partitions(1)
				.replicas(1)
				.build();
	}

	// Where records that could not be processed end up (the error handler in libs/outbox sends them to <topic>.DLT),
	// declared for the topics this service consumes so they exist before the first failure.
	// post-moderated is produced by moderation-service, which declares it; the monolith consumes it and declares the same
	// topic so it exists whichever service starts first (identical settings, so the two declarations agree).
	@Bean
	public NewTopic postModeratedTopic() {
		return TopicBuilder.name(Topics.POST_MODERATED).partitions(1).replicas(1).build();
	}

	@Bean
	public NewTopic postModeratedDeadLetterTopic() {
		return TopicBuilder.name(Topics.POST_MODERATED + ".DLT").partitions(1).replicas(1).build();
	}

	// post-reviewed is produced by moderation-service (the admin queue lives there, ADR-0012) and consumed here; declared
	// on both sides for the same reason as post-moderated.
	@Bean
	public NewTopic postReviewedTopic() {
		return TopicBuilder.name(Topics.POST_REVIEWED).partitions(1).replicas(1).build();
	}

	@Bean
	public NewTopic postReviewedDeadLetterTopic() {
		return TopicBuilder.name(Topics.POST_REVIEWED + ".DLT").partitions(1).replicas(1).build();
	}

	// Produced by the V20 migration through the outbox and consumed by moderation-service, which declares its dead-letter topic.
	@Bean
	public NewTopic reviewItemSeededTopic() {
		return TopicBuilder.name(Topics.REVIEW_ITEM_SEEDED).partitions(1).replicas(1).build();
	}

	// The current username of every user, for notification-service's copy (ADR-0013). Compacted: the latest message per
	// user id is kept, so a new consumer reads the whole state from the start whatever its age. Everything else (one
	// partition, one replica, default compaction timing) is as for the other topics; the data is a few bytes per user.
	@Bean
	public NewTopic userEventsTopic() {
		return TopicBuilder.name(Topics.USER_EVENTS).partitions(1).replicas(1).compact().build();
	}

	// Produced by the V22 migration through the outbox and consumed by notification-service, which declares its dead-letter
	// topic. A normal topic: the copy is read once from the start by a new consumer group.
	@Bean
	public NewTopic notificationImportsTopic() {
		return TopicBuilder.name(Topics.NOTIFICATION_IMPORTS).partitions(1).replicas(1).build();
	}

	// Produced by the V23 migration through the outbox and consumed by media-service, which declares its dead-letter topic.
	// A normal topic: the copy is read once from the start by a new consumer group.
	@Bean
	public NewTopic mediaImportsTopic() {
		return TopicBuilder.name(Topics.MEDIA_IMPORTS).partitions(1).replicas(1).build();
	}

	// Consumed here too since ADR-0017 step 3 (the social profile is fed by it); dead letters as for the other topics we read,
	// declared identically by notification-service and identity-service.
	@Bean
	public NewTopic userEventsDeadLetterTopic() {
		return TopicBuilder.name(Topics.USER_EVENTS + ".DLT").partitions(1).replicas(1).build();
	}

	// The one-time copy of accounts and refresh tokens to identity-service (ADR-0017 step 4): password hashes travel on it, so it
	// is short-lived. One partition keeps the order (users, tokens, links, end marker); a retention of an hour with segments
	// rolled every ten minutes lets Kafka drop it soon after the copy even if nobody deletes it, and the switch deletes it
	// explicitly. identity-service declares it identically and its dead-letter topic.
	@Bean
	public NewTopic identityImportsTopic() {
		return TopicBuilder.name(Topics.IDENTITY_IMPORTS).partitions(1).replicas(1)
				.config(TopicConfig.RETENTION_MS_CONFIG, "3600000")
				.config(TopicConfig.SEGMENT_MS_CONFIG, "600000")
				.build();
	}

}
