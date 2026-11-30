package com.instaklon.moderationservice;

import com.instaklon.events.Topics;
import com.instaklon.events.moderation.ModerationVerdict;
import com.instaklon.events.post.PostUploadedEvent;
import com.instaklon.moderationservice.nsfw.NsfwAssessment;
import com.instaklon.outbox.OutboxPublisher;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

class ModerationServiceIntegrationTest extends ServiceTestBase {

	private static final AtomicLong IDS = new AtomicLong(1_000);

	@Autowired
	KafkaTemplate<String, Object> kafkaTemplate;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	ModerationResultRepository results;

	@Autowired
	ModerationRecorder recorder;

	@Autowired
	MeterRegistry metrics;

	@MockitoSpyBean
	OutboxPublisher outboxPublisher;

	@AfterEach
	void resetFakes() {
		TestBeans.CHECKER.reset();
		reset(outboxPublisher);
	}

	/** A post whose photo is in the fake storage with the given score. */
	private PostUploadedEvent uploaded(int scorePercent) {
		long postId = IDS.incrementAndGet();
		String key = "posts/" + UUID.randomUUID() + ".png";
		TestBeans.STORAGE.put(key, scorePercent);
		return new PostUploadedEvent(postId, 7L, key, "ayse", "caption " + postId, 1_700_000_000_000L + postId, null);
	}

	private void send(PostUploadedEvent event) throws Exception {
		kafkaTemplate.send(Topics.POST_UPLOADED, String.valueOf(event.postId()), event).get();
	}

	private Properties consumerProps() {
		Properties props = new Properties();
		props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
		props.put(ConsumerConfig.GROUP_ID_CONFIG, "check-" + System.nanoTime());
		props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
		props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		return props;
	}

	/** Records with this key on the topic, as Kafka holds them, once at least {@code count} have arrived. */
	private List<ConsumerRecord<String, String>> recordsWithKey(String topic, long key, int count) {
		return recordsWithKey(topic, key, count, 30_000);
	}

	private List<ConsumerRecord<String, String>> recordsWithKey(String topic, long key, int count, long waitMillis) {
		List<ConsumerRecord<String, String>> found = new ArrayList<>();
		try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(consumerProps())) {
			consumer.subscribe(List.of(topic));
			long until = System.currentTimeMillis() + waitMillis;
			while (found.size() < count && System.currentTimeMillis() < until) {
				for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(300))) {
					if (String.valueOf(key).equals(record.key())) {
						found.add(record);
					}
				}
			}
		}
		return found;
	}

	private static String typeHeader(ConsumerRecord<String, String> record) {
		return new String(record.headers().lastHeader("__TypeId__").value(), StandardCharsets.UTF_8);
	}

	private Map<String, Object> resultRow(long postId) {
		return jdbc.queryForMap("select * from moderation_results where post_id = ?", postId);
	}

	private int outboxRowsFor(long postId) {
		return jdbc.queryForObject("select count(*) from outbox_events where topic = ? and event_key = ?", Integer.class,
				Topics.POST_MODERATED, String.valueOf(postId));
	}

	private void awaitResult(long postId) {
		await().atMost(Duration.ofSeconds(20)).until(() -> results.existsById(postId));
	}

	@Test
	void everyVerdictIsStoredAndAnnouncedUnderItsLogicalTypeName() throws Exception {
		Map<Integer, ModerationVerdict> cases = Map.of(10, ModerationVerdict.SAFE, 55, ModerationVerdict.FLAGGED, 90,
				ModerationVerdict.REJECTED);
		for (Map.Entry<Integer, ModerationVerdict> expected : cases.entrySet()) {
			PostUploadedEvent event = uploaded(expected.getKey());

			send(event);
			awaitResult(event.postId());

			Map<String, Object> row = resultRow(event.postId());
			assertThat(row.get("verdict")).isEqualTo(expected.getValue().name());
			assertThat((Double) row.get("score")).isEqualTo(expected.getKey() / 100.0);
			assertThat(row.get("author_id")).isEqualTo(7L);
			assertThat(row.get("media_key")).isEqualTo(event.mediaKey());
			assertThat(row.get("decided_at")).isNotNull();

			List<ConsumerRecord<String, String>> messages = recordsWithKey(Topics.POST_MODERATED, event.postId(), 1);
			assertThat(messages).hasSize(1);
			assertThat(typeHeader(messages.get(0))).isEqualTo("post-moderated");
			assertThat(messages.get(0).value()).contains("\"postId\":" + event.postId())
					.contains("\"verdict\":\"" + expected.getValue() + "\"").contains("\"score\":" + expected.getKey() / 100.0);
		}
	}

	@Test
	void theTraceOfAnUploadContinuesThroughTheConsumerAndTheOutboxIntoTheVerdictMessage() throws Exception {
		PostUploadedEvent event = uploaded(10);
		String traceId = "4bf92f3577b34da6a3ce929d0e0e4736";
		// A plain producer: the application's own template would start a trace of its own and overwrite this header.
		Properties props = new Properties();
		props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
		props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
		props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
		try (KafkaProducer<String, String> producer = new KafkaProducer<>(props)) {
			ProducerRecord<String, String> record = new ProducerRecord<>(Topics.POST_UPLOADED, String.valueOf(event.postId()),
					"{\"postId\":" + event.postId() + ",\"authorId\":7,\"mediaKey\":\"" + event.mediaKey() + "\",\"authorUsername\":\"ayse\",\"caption\":\"c\",\"createdAtMillis\":1700000000000}");
			record.headers().add("__TypeId__", "post-uploaded".getBytes(StandardCharsets.UTF_8));
			record.headers().add("traceparent", ("00-" + traceId + "-00f067aa0ba902b7-01").getBytes(StandardCharsets.UTF_8));
			producer.send(record).get();
		}
		awaitResult(event.postId());

		List<ConsumerRecord<String, String>> messages = recordsWithKey(Topics.POST_MODERATED, event.postId(), 1);
		assertThat(messages).hasSize(1);
		var header = messages.get(0).headers().lastHeader("traceparent");
		assertThat(header).as("traceparent header on post-moderated").isNotNull();
		assertThat(new String(header.value(), StandardCharsets.UTF_8).split("-")[1]).isEqualTo(traceId);
	}

	@Test
	void aSecondPostUploadedForTheSamePostCallsTheModelOnceAndRepeatsTheVerdict() throws Exception {
		PostUploadedEvent event = uploaded(55);

		send(event);
		send(event);

		List<ConsumerRecord<String, String>> messages = recordsWithKey(Topics.POST_MODERATED, event.postId(), 2);
		assertThat(messages).hasSize(2);
		assertThat(messages).allSatisfy(m -> assertThat(m.value()).contains("\"verdict\":\"FLAGGED\""));
		assertThat(TestBeans.CHECKER.calls.get()).isEqualTo(1);
		assertThat(jdbc.queryForObject("select count(*) from moderation_results where post_id = ?", Integer.class,
				event.postId())).isEqualTo(1);
	}

	@Test
	void whenAnotherDeliveryAlreadyStoredTheResultTheStoredVerdictIsAnnouncedAndNothingIsOverwritten() {
		long postId = IDS.incrementAndGet();
		jdbc.update("insert into moderation_results (post_id, author_id, media_key, score, verdict) values (?, 7, ?, ?, ?)",
				postId, "posts/x.png", 0.55, "FLAGGED");

		ModerationResult announced = recorder.record(new PostUploadedEvent(postId, 7L, "posts/x.png", "ayse", "c", 1_700_000_000_000L, null), new NsfwAssessment(0.05, ModerationVerdict.SAFE));

		assertThat(announced.getVerdict()).isEqualTo(ModerationVerdict.FLAGGED);
		assertThat(resultRow(postId).get("verdict")).isEqualTo("FLAGGED");
		assertThat(outboxRowsFor(postId)).isEqualTo(1);
	}

	@Test
	void aMessageWithoutAMediaKeyIsSkippedWithoutDeadLetteringAndTheNextOneIsStillProcessed() throws Exception {
		double before = metrics.counter("instaklon.moderation.skipped", "reason", "no_media_key").count();
		PostUploadedEvent old = new PostUploadedEvent(IDS.incrementAndGet(), null, null, null, null, null, null);
		PostUploadedEvent next = uploaded(10);

		send(old);
		send(next);
		awaitResult(next.postId());

		assertThat(metrics.counter("instaklon.moderation.skipped", "reason", "no_media_key").count()).isEqualTo(before + 1);
		assertThat(results.existsById(old.postId())).isFalse();
		assertThat(outboxRowsFor(old.postId())).isZero();
		assertThat(recordsWithKey(Topics.POST_UPLOADED + ".DLT", old.postId(), 1, 3_000)).isEmpty();
	}

	@Test
	void aMessageWithoutTheDisplayFieldsIsSkippedLikeOneWithoutAMediaKey() throws Exception {
		double before = metrics.counter("instaklon.moderation.skipped", "reason", "no_display_data").count();
		long postId = IDS.incrementAndGet();
		TestBeans.STORAGE.put("posts/v1.png", 10);
		PostUploadedEvent v1 = new PostUploadedEvent(postId, 7L, "posts/v1.png", null, null, null, null);
		PostUploadedEvent next = uploaded(10);

		send(v1);
		send(next);
		awaitResult(next.postId());

		assertThat(metrics.counter("instaklon.moderation.skipped", "reason", "no_display_data").count()).isEqualTo(before + 1);
		assertThat(results.existsById(postId)).isFalse();
	}

	@Test
	void aMessageWhoseHeaderIsTheOldClassNameIsStillUnderstood() throws Exception {
		PostUploadedEvent event = uploaded(10);
		Properties props = new Properties();
		props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
		props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
		props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
		try (KafkaProducer<String, String> producer = new KafkaProducer<>(props)) {
			ProducerRecord<String, String> record = new ProducerRecord<>(Topics.POST_UPLOADED, String.valueOf(event.postId()),
					"{\"postId\":" + event.postId() + ",\"authorId\":7,\"mediaKey\":\"" + event.mediaKey() + "\",\"authorUsername\":\"ayse\",\"caption\":\"c\",\"createdAtMillis\":1700000000000}");
			record.headers().add("__TypeId__", "com.instaklon.post.event.PostUploadedEvent".getBytes(StandardCharsets.UTF_8));
			producer.send(record).get();
		}

		awaitResult(event.postId());
		assertThat(resultRow(event.postId()).get("verdict")).isEqualTo("SAFE");
	}

	@Test
	void aModelFailureIsRetriedThenDeadLetteredAndTheConsumerContinues() throws Exception {
		PostUploadedEvent failing = uploaded(95);
		PostUploadedEvent fine = uploaded(10);
		TestBeans.CHECKER.failAtOrAbove = 90;

		send(failing);
		send(fine);
		awaitResult(fine.postId());

		List<ConsumerRecord<String, String>> dead = recordsWithKey(Topics.POST_UPLOADED + ".DLT", failing.postId(), 1);
		assertThat(dead).hasSize(1);
		assertThat(dead.get(0).value()).contains("\"postId\":" + failing.postId());
		assertThat(dead.get(0).headers().lastHeader("kafka_dlt-exception-message")).isNotNull();
		// max-attempts=3 in the test configuration: the first delivery and two retries, plus the good message.
		assertThat(TestBeans.CHECKER.calls.get()).isEqualTo(3 + 1);
		assertThat(results.existsById(failing.postId())).isFalse();
		assertThat(outboxRowsFor(failing.postId())).isZero();
	}

	@Test
	void aPhotoMediaServiceDoesNotHaveIsDeadLetteredToo() throws Exception {
		PostUploadedEvent missing = new PostUploadedEvent(IDS.incrementAndGet(), 7L, "posts/never-uploaded.png", "ayse", "never", 1_700_000_000_000L, null);

		send(missing);

		assertThat(recordsWithKey(Topics.POST_UPLOADED + ".DLT", missing.postId(), 1)).hasSize(1);
		assertThat(results.existsById(missing.postId())).isFalse();
	}

	@Test
	void theResultAndTheOutboxRowAreCommittedTogetherOrNotAtAll() {
		long postId = IDS.incrementAndGet();
		doThrow(new IllegalStateException("outbox down")).when(outboxPublisher).publish(eq(Topics.POST_MODERATED), any(), any());

		assertThatThrownBy(() -> recorder.record(new PostUploadedEvent(postId, 7L, "posts/y.png", "ayse", "c", 1_700_000_000_000L, null), new NsfwAssessment(0.9, ModerationVerdict.REJECTED)))
				.isInstanceOf(IllegalStateException.class);

		assertThat(results.existsById(postId)).isFalse();
		assertThat(outboxRowsFor(postId)).isZero();
	}

	@Test
	void theRelaySendsTheOutboxRowAndStampsIt() throws Exception {
		PostUploadedEvent event = uploaded(10);

		send(event);
		awaitResult(event.postId());

		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(jdbc.queryForObject(
				"select count(*) from outbox_events where event_key = ? and sent_at is not null", Integer.class,
				String.valueOf(event.postId()))).isEqualTo(1));
	}

}
