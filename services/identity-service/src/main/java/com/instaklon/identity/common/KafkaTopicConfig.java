package com.instaklon.identity.common;

import com.instaklon.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaTopicConfig {

	// Produced here through the outbox (ADR-0013, ADR-0017). core-service and notification-service declare the topic too,
	// with exactly these settings (compacted, one partition, one replica), so the declarations agree whichever service
	// starts first and Kafka's admin client never sees a conflicting one.
	@Bean
	public NewTopic userEventsTopic() {
		return TopicBuilder.name(Topics.USER_EVENTS).partitions(1).replicas(1).compact().build();
	}

}
