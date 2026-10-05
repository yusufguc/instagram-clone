package com.instaklon.common;

import com.instaklon.notification.NotificationPublisher;
import com.instaklon.post.PostService;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaTopicConfig {

	@Bean
	public NewTopic postUploadedTopic() {
		return TopicBuilder.name(PostService.POST_UPLOADED_TOPIC)
				.partitions(1)
				.replicas(1)
				.build();
	}

	@Bean
	public NewTopic notificationsTopic() {
		return TopicBuilder.name(NotificationPublisher.NOTIFICATIONS_TOPIC)
				.partitions(1)
				.replicas(1)
				.build();
	}

}
