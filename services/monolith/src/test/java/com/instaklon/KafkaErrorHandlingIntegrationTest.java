package com.instaklon;

import com.instaklon.events.Topics;
import com.instaklon.events.EventTypes;
import com.instaklon.events.moderation.ModerationVerdict;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The failure policy from libs/outbox (ErrorHandlingDeserializer + DefaultErrorHandler with a dead-letter topic),
 * seen through a real consumer of the monolith (post-moderated, its verdict listener): a message nobody can read must not stop the topic.
 */
class KafkaErrorHandlingIntegrationTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	PostRepository postRepository;

	@Autowired
	KafkaTemplate<String, Object> kafkaTemplate;

	@Autowired
	CommonErrorHandler errorHandler;

	@Test
	void theListenerContainersUseTheSharedErrorHandler() {
		assertThat(errorHandler).isInstanceOf(DefaultErrorHandler.class);
	}

	@Test
	void anUnreadableMessageGoesToTheDeadLetterTopicAndTheNextOneIsStillProcessed() throws Exception {
		AuthResponse user = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("dlt_user", "dlt_user@example.com", "password123"), AuthResponse.class).getBody();
		byte[] garbage = "this is {not json".getBytes(StandardCharsets.UTF_8);
		String key = "dlt-" + UUID.randomUUID();

		Properties producerProps = new Properties();
		producerProps.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
		producerProps.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
		producerProps.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class);
		try (KafkaProducer<String, byte[]> producer = new KafkaProducer<>(producerProps)) {
			ProducerRecord<String, byte[]> bad = new ProducerRecord<>(Topics.POST_MODERATED, key, garbage);
			bad.headers().add("__TypeId__", EventTypes.POST_MODERATED.getBytes(StandardCharsets.UTF_8));
			producer.send(bad).get();
		}
		Post pending = postRepository.save(Post.builder().userId(user.userId()).caption("dlt").status(PostStatus.PENDING)
				.mediaKey("m/dlt-" + java.util.UUID.randomUUID()).thumbnailKey("t/dlt").build());
		deliverVerdict(pending.getId(), ModerationVerdict.SAFE);

		await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
				assertThat(postRepository.findById(pending.getId()).orElseThrow().getStatus()).isEqualTo(PostStatus.PUBLISHED));

		Properties consumerProps = new Properties();
		consumerProps.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
		consumerProps.put(ConsumerConfig.GROUP_ID_CONFIG, "dlt-check-" + System.nanoTime());
		consumerProps.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
		consumerProps.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		consumerProps.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class);
		ConsumerRecord<String, byte[]> dead = null;
		try (KafkaConsumer<String, byte[]> consumer = new KafkaConsumer<>(consumerProps)) {
			consumer.subscribe(List.of(Topics.POST_MODERATED + ".DLT"));
			long until = System.currentTimeMillis() + 20_000;
			while (dead == null && System.currentTimeMillis() < until) {
				for (ConsumerRecord<String, byte[]> record : consumer.poll(Duration.ofMillis(500))) {
					if (key.equals(record.key())) {
						dead = record;
					}
				}
			}
		}
		assertThat(dead).as("record on post-moderated.DLT").isNotNull();
		assertThat(dead.value()).isEqualTo(garbage);
		assertThat(dead.headers().lastHeader("kafka_dlt-original-topic")).isNotNull();
		assertThat(dead.headers().lastHeader("kafka_dlt-exception-fqcn")).isNotNull();
	}

}
