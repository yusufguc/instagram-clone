package com.instaklon.notificationservice;

import com.instaklon.events.Topics;
import com.instaklon.events.notification.NotificationEvent;
import com.instaklon.events.notification.NotificationImportedEvent;
import com.instaklon.events.notification.NotificationType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** The one-time copy of core-service's notifications (ADR-0013, step 3): the archive is stored exactly, and twice is once. */
class NotificationImportConsumerTest extends ServiceTestBase {

	private static final AtomicLong USERS = new AtomicLong(700_000);

	@Autowired
	KafkaTemplate<String, Object> kafkaTemplate;

	@Autowired
	JdbcTemplate jdbc;

	private void sendImport(NotificationImportedEvent event) throws Exception {
		kafkaTemplate.send(Topics.NOTIFICATION_IMPORTS, String.valueOf(event.recipientUserId()), event).get();
	}

	private List<Map<String, Object>> rowsOf(long recipient) {
		return jdbc.queryForList("SELECT type, actor_user_id, post_id, read, created_at, event_id FROM notifications"
				+ " WHERE recipient_user_id = ? ORDER BY id", recipient);
	}

	/** One partition, one consumer: once the marker import is stored, everything sent before it has been handled. */
	private void awaitMarker() throws Exception {
		long marker = USERS.incrementAndGet();
		sendImport(new NotificationImportedEvent(UUID.randomUUID(), marker, NotificationType.FOLLOW, 1L, null, false, 1L));
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(rowsOf(marker)).hasSize(1));
	}

	@Test
	void anImportedNotificationIsInsertedAsItIsReadFlagAndCreatedAtIncluded() throws Exception {
		long recipient = USERS.incrementAndGet();
		UUID id = UUID.randomUUID();
		Instant created = Instant.parse("2025-05-06T07:08:09.123Z");
		sendImport(new NotificationImportedEvent(id, recipient, NotificationType.LIKE, 11L, 22L, true, created.toEpochMilli()));
		awaitMarker();

		assertThat(rowsOf(recipient)).singleElement().satisfies(row -> {
			assertThat(row.get("type")).isEqualTo("LIKE");
			assertThat(row.get("actor_user_id")).isEqualTo(11L);
			assertThat(row.get("post_id")).isEqualTo(22L);
			assertThat(row.get("read")).isEqualTo(true);
			assertThat(((java.sql.Timestamp) row.get("created_at")).toInstant()).isEqualTo(created);
			assertThat(row.get("event_id")).isEqualTo(id);
		});
	}

	@Test
	void aRowTheShadowAlreadyStoredGetsTheImportedReadFlagAndCreatedAt() throws Exception {
		long recipient = USERS.incrementAndGet();
		UUID id = UUID.randomUUID();
		kafkaTemplate.send(Topics.NOTIFICATIONS, String.valueOf(recipient),
				new NotificationEvent(NotificationType.COMMENT, recipient, 5L, 6L, id)).get();
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(rowsOf(recipient)).hasSize(1));
		assertThat(rowsOf(recipient).get(0).get("read")).isEqualTo(false);
		Instant created = Instant.parse("2024-01-02T03:04:05.678Z");

		sendImport(new NotificationImportedEvent(id, recipient, NotificationType.COMMENT, 5L, 6L, true, created.toEpochMilli()));
		awaitMarker();

		assertThat(rowsOf(recipient)).singleElement().satisfies(row -> {
			assertThat(row.get("read")).isEqualTo(true);
			assertThat(((java.sql.Timestamp) row.get("created_at")).toInstant()).isEqualTo(created);
		});
	}

	@Test
	void theSameImportTwiceLeavesOneRow() throws Exception {
		long recipient = USERS.incrementAndGet();
		NotificationImportedEvent event = new NotificationImportedEvent(UUID.randomUUID(), recipient, NotificationType.FOLLOW, 3L, null,
				false, 1_700_000_000_000L);
		sendImport(event);
		sendImport(event);
		awaitMarker();

		assertThat(rowsOf(recipient)).hasSize(1);
	}

	@Test
	void aLaterImportOfTheSameEventKeepsTheLatestReadFlag() throws Exception {
		long recipient = USERS.incrementAndGet();
		UUID id = UUID.randomUUID();
		sendImport(new NotificationImportedEvent(id, recipient, NotificationType.FOLLOW, 3L, null, false, 1_700_000_000_000L));
		sendImport(new NotificationImportedEvent(id, recipient, NotificationType.FOLLOW, 3L, null, true, 1_700_000_000_000L));
		awaitMarker();

		assertThat(rowsOf(recipient)).singleElement().satisfies(row -> assertThat(row.get("read")).isEqualTo(true));
	}

	@Test
	void aStaleSecondCopyNeverMarksAReadNotificationUnread() throws Exception {
		long recipient = USERS.incrementAndGet();
		UUID id = UUID.randomUUID();
		sendImport(new NotificationImportedEvent(id, recipient, NotificationType.FOLLOW, 3L, null, true, 1_700_000_000_000L));
		sendImport(new NotificationImportedEvent(id, recipient, NotificationType.FOLLOW, 3L, null, false, 1_700_000_000_000L));
		awaitMarker();

		assertThat(rowsOf(recipient)).singleElement().satisfies(row -> assertThat(row.get("read")).isEqualTo(true));
	}

	@Test
	void theDuplicateLikeRuleDoesNotApplyToTheArchive() throws Exception {
		long recipient = USERS.incrementAndGet();
		sendImport(new NotificationImportedEvent(UUID.randomUUID(), recipient, NotificationType.LIKE, 8L, 9L, false, 1_700_000_000_000L));
		sendImport(new NotificationImportedEvent(UUID.randomUUID(), recipient, NotificationType.LIKE, 8L, 9L, true, 1_700_000_001_000L));
		awaitMarker();

		assertThat(rowsOf(recipient)).as("core-service holds both rows, so both are copied").hasSize(2);
	}

	@Test
	void aDerivedIdFromARowWithoutAnEventIdWorksLikeAnyOther() throws Exception {
		long recipient = USERS.incrementAndGet();
		UUID derived = jdbc.queryForObject("SELECT md5('monolith-notification-' || 12345)::uuid", UUID.class);
		NotificationImportedEvent event = new NotificationImportedEvent(derived, recipient, NotificationType.POST_REJECTED, null, 4L,
				true, 1_600_000_000_000L);
		sendImport(event);
		sendImport(event);
		awaitMarker();

		assertThat(rowsOf(recipient)).singleElement().satisfies(row -> {
			assertThat(row.get("event_id")).isEqualTo(derived);
			assertThat(row.get("actor_user_id")).isNull();
		});
	}

}
