package com.instaklon.notificationservice;

import com.instaklon.events.Topics;
import com.instaklon.events.notification.NotificationEvent;
import com.instaklon.events.notification.NotificationType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class NotificationConsumerTest extends ServiceTestBase {

	private static final AtomicLong IDS = new AtomicLong(10_000);

	@Autowired
	KafkaTemplate<String, Object> kafkaTemplate;

	@Autowired
	JdbcTemplate jdbc;

	private void send(NotificationEvent event) throws Exception {
		kafkaTemplate.send(Topics.NOTIFICATIONS, String.valueOf(event.recipientUserId()), event).get();
	}

	/** Every test uses its own recipient, so tests do not see each other's rows. Waits until a closing marker is stored. */
	private List<String> rowsOf(long recipient) {
		return jdbc.queryForList("SELECT type || '|' || coalesce(actor_user_id::text, '-') || '|' || coalesce(post_id::text, '-')"
				+ " || '|' || coalesce(event_id::text, '-') FROM notifications WHERE recipient_user_id = ? ORDER BY id",
				String.class, recipient);
	}

	private void awaitMarker(long recipient) throws Exception {
		// Same key, one partition: once the marker is stored everything sent before it has been handled.
		NotificationEvent marker = new NotificationEvent(NotificationType.POST_RESTORED, recipient, null, 999_999L);
		send(marker);
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(rowsOf(recipient))
				.anyMatch(row -> row.contains(marker.eventId().toString())));
	}

	@Test
	void aRowIsWrittenPerEvent() throws Exception {
		long recipient = IDS.incrementAndGet();
		NotificationEvent follow = new NotificationEvent(NotificationType.FOLLOW, recipient, 5L, null);
		NotificationEvent comment = new NotificationEvent(NotificationType.COMMENT, recipient, 6L, 42L);
		send(follow);
		send(comment);
		awaitMarker(recipient);

		assertThat(rowsOf(recipient)).startsWith("FOLLOW|5|-|" + follow.eventId(), "COMMENT|6|42|" + comment.eventId());
		assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE recipient_user_id = ? AND NOT read", Long.class,
				recipient)).isEqualTo(3);
	}

	@Test
	void theSameEventIdTwiceIsOneRow() throws Exception {
		long recipient = IDS.incrementAndGet();
		NotificationEvent event = new NotificationEvent(NotificationType.COMMENT, recipient, 5L, 42L);
		send(event);
		send(event);
		awaitMarker(recipient);

		assertThat(rowsOf(recipient)).filteredOn(row -> row.contains(event.eventId().toString())).hasSize(1);
	}

	@Test
	void aSecondLikeOfTheSamePostByTheSameActorIsSkipped() throws Exception {
		long recipient = IDS.incrementAndGet();
		send(new NotificationEvent(NotificationType.LIKE, recipient, 5L, 42L));
		send(new NotificationEvent(NotificationType.LIKE, recipient, 5L, 42L));
		send(new NotificationEvent(NotificationType.LIKE, recipient, 6L, 42L));
		awaitMarker(recipient);

		assertThat(rowsOf(recipient)).filteredOn(row -> row.startsWith("LIKE")).hasSize(2);
	}

	@Test
	void twoDistinctCommentsAreTwoRowsAndAnEventWithoutAnIdIsStored() throws Exception {
		long recipient = IDS.incrementAndGet();
		send(new NotificationEvent(NotificationType.COMMENT, recipient, 5L, 42L));
		send(new NotificationEvent(NotificationType.COMMENT, recipient, 5L, 42L));
		send(new NotificationEvent(NotificationType.FOLLOW, recipient, 5L, null, null));
		awaitMarker(recipient);

		assertThat(rowsOf(recipient)).filteredOn(row -> row.startsWith("COMMENT")).hasSize(2);
		assertThat(rowsOf(recipient)).contains("FOLLOW|5|-|-");
	}

	/**
	 * The rules in one sequence (the one core-service's consumer was checked with, before it was removed): a repeated like
	 * with another event id, a redelivered comment, a rejection without an actor, an event without an id.
	 */
	@Test
	void theContractSequenceEndsWithTheExpectedRows() throws Exception {
		long recipient = IDS.incrementAndGet();
		UUID like = UUID.fromString("00000000-0000-0000-0000-000000000001");
		UUID likeAgain = UUID.fromString("00000000-0000-0000-0000-000000000002");
		UUID comment = UUID.fromString("00000000-0000-0000-0000-000000000003");
		UUID rejected = UUID.fromString("00000000-0000-0000-0000-000000000004");
		send(new NotificationEvent(NotificationType.LIKE, recipient, 5L, 42L, like));
		send(new NotificationEvent(NotificationType.LIKE, recipient, 5L, 42L, likeAgain));
		send(new NotificationEvent(NotificationType.COMMENT, recipient, 5L, 42L, comment));
		send(new NotificationEvent(NotificationType.COMMENT, recipient, 5L, 42L, comment));
		send(new NotificationEvent(NotificationType.POST_REJECTED, recipient, null, 42L, rejected));
		send(new NotificationEvent(NotificationType.FOLLOW_ACCEPTED, recipient, 5L, null, null));
		awaitMarker(recipient);

		assertThat(jdbc.queryForList("SELECT type || '|' || coalesce(actor_user_id::text, '-') || '|' || coalesce(post_id::text, '-')"
				+ " || '|' || coalesce(event_id::text, '-') FROM notifications WHERE recipient_user_id = ? AND post_id IS DISTINCT FROM 999999"
				+ " ORDER BY id", String.class, recipient)).containsExactly(
						"LIKE|5|42|" + like, "COMMENT|5|42|" + comment, "POST_REJECTED|-|42|" + rejected, "FOLLOW_ACCEPTED|5|-|-");
	}

}
