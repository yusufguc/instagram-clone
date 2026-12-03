package com.instaklon.identity.common;

import com.instaklon.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaTopicConfig {

	// Produced here through the outbox (ADR-0013, ADR-0017). The monolith and notification-service declare the topic too,
	// with exactly these settings (compacted, one partition, one replica), so the declarations agree whichever service
	// starts first and Kafka's admin client never sees a conflicting one.
	@Bean
	public NewTopic userEventsTopic() {
		return TopicBuilder.name(Topics.USER_EVENTS).partitions(1).replicas(1).compact().build();
	}

	// The one-time copy of the monolith's accounts and refresh tokens (ADR-0017 step 4): produced by the monolith, which declares it
	// with exactly these settings. Short-lived because it carries password hashes; its dead letters hold the same data, so they
	// are kept just as briefly.
	@Bean
	public NewTopic identityImportsTopic() {
		return TopicBuilder.name(Topics.IDENTITY_IMPORTS).partitions(1).replicas(1)
				.config(TopicConfig.RETENTION_MS_CONFIG, "3600000")
				.config(TopicConfig.SEGMENT_MS_CONFIG, "600000")
				.build();
	}

	@Bean
	public NewTopic identityImportsDeadLetterTopic() {
		return TopicBuilder.name(Topics.IDENTITY_IMPORTS + ".DLT").partitions(1).replicas(1)
				.config(TopicConfig.RETENTION_MS_CONFIG, "3600000")
				.config(TopicConfig.SEGMENT_MS_CONFIG, "600000")
				.build();
	}

}
