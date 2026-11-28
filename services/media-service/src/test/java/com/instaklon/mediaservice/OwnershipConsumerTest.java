package com.instaklon.mediaservice;

import com.instaklon.events.Topics;
import com.instaklon.events.media.MediaImportedEvent;
import com.instaklon.events.post.PostUploadedEvent;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Step 2 of ADR-0014: the ownership copy. Both topics write the same row; twice, or in either order, is once; a message
 * that knows less never erases what another one told. Real Kafka and Postgres; each test uses keys of its own.
 */
class OwnershipConsumerTest extends ServiceTestBase {

	private static final AtomicLong IDS = new AtomicLong(800_000);

	@Autowired
	KafkaTemplate<String, Object> kafkaTemplate;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	MeterRegistry metrics;

	@Autowired
	OwnershipRepository ownership;

	private static String newKey() {
		return "posts/own-" + UUID.randomUUID() + ".png";
	}

	private void send(String topic, String key, Object event) throws Exception {
		kafkaTemplate.send(topic, key, event).get();
	}

	private List<Map<String, Object>> rows(String mediaKey) {
		return jdbc.queryForList("SELECT media_key, thumbnail_key, owner_user_id, post_id, created_at FROM media_objects"
				+ " WHERE media_key = ?", mediaKey);
	}

	/**
	 * One partition per topic and one consumer per topic: once the marker is stored, everything sent to that topic before
	 * it has been handled.
	 */
	private void awaitImportMarker() throws Exception {
		String marker = newKey();
		send(Topics.MEDIA_IMPORTS, "marker", new MediaImportedEvent(marker, null, IDS.incrementAndGet(), null, 1L));
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(rows(marker)).hasSize(1));
	}

	private void awaitPostUploadedMarker() throws Exception {
		String marker = newKey();
		send(Topics.POST_UPLOADED, "marker", new PostUploadedEvent(IDS.incrementAndGet(), IDS.incrementAndGet(), marker, "u", "c", 1L, null));
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(rows(marker)).hasSize(1));
	}

	private double skipped() {
		return metrics.counter("instaklon.media.skipped", "reason", "incomplete_post_uploaded").count();
	}

	@Test
	void anImportedPhotoIsStoredWithEveryField() throws Exception {
		String key = newKey();
		long owner = IDS.incrementAndGet(), post = IDS.incrementAndGet();
		Instant created = Instant.parse("2025-05-06T07:08:09.123Z");
		send(Topics.MEDIA_IMPORTS, String.valueOf(owner), new MediaImportedEvent(key, key + ".thumb", owner, post, created.toEpochMilli()));
		awaitImportMarker();

		assertThat(rows(key)).singleElement().satisfies(row -> {
			assertThat(row.get("thumbnail_key")).isEqualTo(key + ".thumb");
			assertThat(row.get("owner_user_id")).isEqualTo(owner);
			assertThat(row.get("post_id")).isEqualTo(post);
			assertThat(((Timestamp) row.get("created_at")).toInstant()).isEqualTo(created);
		});
	}

	@Test
	void theSameImportTwiceLeavesOneRow() throws Exception {
		String key = newKey();
		long owner = IDS.incrementAndGet();
		MediaImportedEvent event = new MediaImportedEvent(key, null, owner, IDS.incrementAndGet(), 1_700_000_000_000L);
		send(Topics.MEDIA_IMPORTS, String.valueOf(owner), event);
		send(Topics.MEDIA_IMPORTS, String.valueOf(owner), event);
		awaitImportMarker();

		assertThat(rows(key)).hasSize(1);
	}

	@Test
	void postUploadedThenImportedForTheSamePhotoIsOneRowWithEveryField() throws Exception {
		String key = newKey();
		long owner = IDS.incrementAndGet(), post = IDS.incrementAndGet();
		send(Topics.POST_UPLOADED, String.valueOf(post), new PostUploadedEvent(post, owner, key, "ayse", "c", 1_700_000_000_000L, key + ".thumb"));
		awaitPostUploadedMarker();
		send(Topics.MEDIA_IMPORTS, String.valueOf(owner), new MediaImportedEvent(key, key + ".thumb", owner, post, 1_700_000_000_000L));
		awaitImportMarker();

		assertThat(rows(key)).singleElement().satisfies(row -> {
			assertThat(row.get("thumbnail_key")).isEqualTo(key + ".thumb");
			assertThat(row.get("owner_user_id")).isEqualTo(owner);
			assertThat(row.get("post_id")).isEqualTo(post);
		});
	}

	@Test
	void importedThenPostUploadedForTheSamePhotoIsOneRowWithEveryField() throws Exception {
		String key = newKey();
		long owner = IDS.incrementAndGet(), post = IDS.incrementAndGet();
		send(Topics.MEDIA_IMPORTS, String.valueOf(owner), new MediaImportedEvent(key, key + ".thumb", owner, post, 1_700_000_000_000L));
		awaitImportMarker();
		send(Topics.POST_UPLOADED, String.valueOf(post), new PostUploadedEvent(post, owner, key, "ayse", "c", 1_700_000_000_000L, key + ".thumb"));
		awaitPostUploadedMarker();

		assertThat(rows(key)).singleElement().satisfies(row -> {
			assertThat(row.get("thumbnail_key")).isEqualTo(key + ".thumb");
			assertThat(row.get("owner_user_id")).isEqualTo(owner);
			assertThat(row.get("post_id")).isEqualTo(post);
		});
	}

	@Test
	void aSecondMessageAddsWhatTheFirstOneDidNotKnow() throws Exception {
		String key = newKey();
		long owner = IDS.incrementAndGet(), post = IDS.incrementAndGet();
		// the first message knows neither the post nor the thumbnail; the second knows both
		send(Topics.MEDIA_IMPORTS, String.valueOf(owner), new MediaImportedEvent(key, null, owner, null, 1_700_000_000_000L));
		awaitImportMarker();
		assertThat(rows(key)).singleElement().satisfies(row -> assertThat(row.get("post_id")).isNull());
		send(Topics.POST_UPLOADED, String.valueOf(post), new PostUploadedEvent(post, owner, key, "ayse", "c", 1_700_000_000_000L, key + ".thumb"));
		awaitPostUploadedMarker();

		assertThat(rows(key)).singleElement().satisfies(row -> {
			assertThat(row.get("post_id")).isEqualTo(post);
			assertThat(row.get("thumbnail_key")).isEqualTo(key + ".thumb");
		});
	}

	@Test
	void aPostUploadedWithoutAThumbnailDoesNotEraseAnExistingOne() throws Exception {
		String key = newKey();
		long owner = IDS.incrementAndGet(), post = IDS.incrementAndGet();
		send(Topics.MEDIA_IMPORTS, String.valueOf(owner), new MediaImportedEvent(key, key + ".thumb", owner, post, 1_700_000_000_000L));
		awaitImportMarker();
		// what the monolith sent before the event carried the thumbnail, or a sweeper re-send of an older message
		send(Topics.POST_UPLOADED, String.valueOf(post), new PostUploadedEvent(post, owner, key, "ayse", "c", 1_700_000_000_000L, null));
		awaitPostUploadedMarker();

		assertThat(rows(key)).singleElement().satisfies(row -> assertThat(row.get("thumbnail_key")).isEqualTo(key + ".thumb"));
	}

	@Test
	void anImportWithoutAPostDoesNotEraseTheOneAlreadyStoredAndAnEarlierTimeWins() throws Exception {
		String key = newKey();
		long owner = IDS.incrementAndGet(), post = IDS.incrementAndGet();
		Instant early = Instant.parse("2024-01-01T00:00:00Z");
		send(Topics.POST_UPLOADED, String.valueOf(post), new PostUploadedEvent(post, owner, key, "ayse", "c", early.toEpochMilli(), null));
		awaitPostUploadedMarker();
		send(Topics.MEDIA_IMPORTS, String.valueOf(owner), new MediaImportedEvent(key, null, owner, null, early.plusSeconds(3600).toEpochMilli()));
		awaitImportMarker();

		assertThat(rows(key)).singleElement().satisfies(row -> {
			assertThat(row.get("post_id")).isEqualTo(post);
			assertThat(((Timestamp) row.get("created_at")).toInstant()).isEqualTo(early);
		});
	}

	@Test
	void aPostUploadedWithoutATimeStillGetsARow() throws Exception {
		String key = newKey();
		long owner = IDS.incrementAndGet(), post = IDS.incrementAndGet();
		Instant before = Instant.now().minusSeconds(1);
		send(Topics.POST_UPLOADED, String.valueOf(post), new PostUploadedEvent(post, owner, key, null, null, null, null));
		awaitPostUploadedMarker();

		assertThat(rows(key)).singleElement().satisfies(row ->
				assertThat(((Timestamp) row.get("created_at")).toInstant()).isAfter(before));
	}

	@Test
	void aPostUploadedWithoutMediaKeyPostIdOrAuthorIdIsSkippedNotRecordedNotDeadLettered() throws Exception {
		long owner = IDS.incrementAndGet(), post = IDS.incrementAndGet();
		String noAuthorKey = newKey(), noPostKey = newKey();
		String dltKey = "skip-" + UUID.randomUUID();
		double before = skipped();
		send(Topics.POST_UPLOADED, dltKey, new PostUploadedEvent(post, owner, null, "u", "c", 1L, null));
		send(Topics.POST_UPLOADED, dltKey, new PostUploadedEvent(post, null, noAuthorKey, "u", "c", 1L, null));
		send(Topics.POST_UPLOADED, dltKey, new PostUploadedEvent(null, owner, noPostKey, "u", "c", 1L, null));
		awaitPostUploadedMarker();

		assertThat(skipped() - before).isEqualTo(3.0);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM media_objects WHERE media_key IN (?, ?)", Long.class, noAuthorKey, noPostKey))
				.isZero();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM media_objects WHERE post_id = ?", Long.class, post)).isZero();
		assertThat(deadLettered(Topics.POST_UPLOADED + ".DLT", dltKey)).as("skipped, not dead-lettered").isEmpty();
	}

	@Test
	void checkOwnerIsTrueForTheOwnerAndFalseForAnotherUserAfterAConsumedEvent() throws Exception {
		String key = newKey();
		long owner = IDS.incrementAndGet(), other = IDS.incrementAndGet(), post = IDS.incrementAndGet();
		send(Topics.POST_UPLOADED, String.valueOf(post), new PostUploadedEvent(post, owner, key, "ayse", "c", 1_700_000_000_000L, key + ".thumb"));
		awaitPostUploadedMarker();

		assertThat(ownership.thumbnailKeyIfOwnedBy(key, owner)).contains(key + ".thumb");
		assertThat(ownership.thumbnailKeyIfOwnedBy(key, other)).isEmpty();
	}

	@Test
	void anImportWithoutAnOwnerCannotBeStoredAndGoesToTheDeadLetterTopicWhileTheNextOneIsStored() throws Exception {
		String badKey = newKey(), goodKey = newKey();
		String dltKey = "dlt-" + UUID.randomUUID();
		long owner = IDS.incrementAndGet();
		send(Topics.MEDIA_IMPORTS, dltKey, new MediaImportedEvent(badKey, null, null, 1L, 1L));
		send(Topics.MEDIA_IMPORTS, String.valueOf(owner), new MediaImportedEvent(goodKey, null, owner, 1L, 1L));
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(rows(goodKey)).hasSize(1));

		assertThat(rows(badKey)).isEmpty();
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
				assertThat(deadLettered(Topics.MEDIA_IMPORTS + ".DLT", dltKey)).isNotEmpty());
	}

	private List<ConsumerRecord<String, byte[]>> deadLettered(String topic, String key) {
		Properties props = new Properties();
		props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
		props.put(ConsumerConfig.GROUP_ID_CONFIG, "dlt-check-" + System.nanoTime());
		props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
		props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class);
		List<ConsumerRecord<String, byte[]>> found = new java.util.ArrayList<>();
		try (KafkaConsumer<String, byte[]> consumer = new KafkaConsumer<>(props)) {
			consumer.subscribe(List.of(topic));
			long until = System.currentTimeMillis() + 3_000;
			while (System.currentTimeMillis() < until) {
				for (ConsumerRecord<String, byte[]> record : consumer.poll(Duration.ofMillis(500))) {
					if (key.equals(record.key())) {
						found.add(record);
					}
				}
			}
		}
		return found;
	}

}
