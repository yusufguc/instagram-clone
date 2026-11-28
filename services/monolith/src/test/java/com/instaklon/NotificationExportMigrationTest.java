package com.instaklon;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.instaklon.events.Topics;
import com.instaklon.events.notification.NotificationImportedEvent;
import com.instaklon.events.notification.NotificationType;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V22 exports every notification to notification-service (ADR-0013, step 3). Flyway has already run it on an empty
 * database, so the script is run again here, against notifications that exist now.
 */
class NotificationExportMigrationTest extends IntegrationTestBase {

	private static final ObjectMapper JSON = new ObjectMapper();

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	PostRepository posts;

	@Autowired
	JdbcTemplate jdbc;

	// notifications reference users and posts, so these must exist.
	private AuthResponse user(String name) {
		return restTemplate.postForEntity("/api/auth/register", new RegisterRequest(name, name + "@example.com", "password123"),
				AuthResponse.class).getBody();
	}

	private Long post(AuthResponse author, String caption) {
		return posts.save(Post.builder().userId(author.userId()).caption(caption).status(PostStatus.PUBLISHED)
				.mediaKey("m/" + java.util.UUID.randomUUID() + "/" + caption).thumbnailKey("t/" + caption).build()).getId();
	}

	// The table has no entity any more (it is an archive, ADR-0013 step 4): rows are written with SQL, as old ones were.
	private long save(long recipient, NotificationType type, Long actor, Long post, UUID eventId, boolean read, Instant createdAt) {
		return jdbc.queryForObject("INSERT INTO notifications (recipient_user_id, type, actor_user_id, post_id, event_id, read, created_at)"
				+ " VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id", Long.class, recipient, type.name(), actor, post, eventId, read,
				java.sql.Timestamp.from(createdAt));
	}

	private void runExport() throws Exception {
		jdbc.update("DELETE FROM outbox_events WHERE topic = ?", Topics.NOTIFICATION_IMPORTS);
		jdbc.execute(new String(new ClassPathResource("db/migration/V22__export_notifications_to_notification_service.sql")
				.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
	}

	private Map<String, NotificationImportedEvent> exported() throws Exception {
		List<Map<String, Object>> rows = jdbc.queryForList(
				"SELECT event_key, payload_type, payload FROM outbox_events WHERE topic = ?", Topics.NOTIFICATION_IMPORTS);
		assertThat(rows).extracting(row -> row.get("payload_type")).containsOnly("notification-imported");
		Map<String, NotificationImportedEvent> byRecipientAndPost = new java.util.HashMap<>();
		for (Map<String, Object> row : rows) {
			NotificationImportedEvent event = JSON.readValue((String) row.get("payload"), NotificationImportedEvent.class);
			assertThat(row.get("event_key")).as("key is the recipient").isEqualTo(event.recipientUserId().toString());
			byRecipientAndPost.put(event.recipientUserId() + ":" + event.postId(), event);
		}
		return byRecipientAndPost;
	}

	@Test
	void everyNotificationIsExportedWithItsReadFlagAndCreatedAt() throws Exception {
		AuthResponse r1 = user("exp_r1"), r2 = user("exp_r2"), r3 = user("exp_r3"), actor = user("exp_actor");
		Long postId = post(actor, "exp one");
		UUID known = UUID.randomUUID();
		Instant created = Instant.parse("2026-03-04T05:06:07.891Z");
		Instant createdLegacy = Instant.parse("2025-01-02T03:04:05.006Z");
		save(r1.userId(), NotificationType.LIKE, actor.userId(), postId, known, true, created);
		save(r2.userId(), NotificationType.FOLLOW, actor.userId(), null, null, false, createdLegacy);
		save(r3.userId(), NotificationType.POST_REJECTED, null, postId, null, true, Instant.parse("2025-06-01T00:00:00Z"));
		runExport();

		Map<String, NotificationImportedEvent> events = exported();

		assertThat(events.get(r1.userId() + ":" + postId)).isEqualTo(new NotificationImportedEvent(known, r1.userId(),
				NotificationType.LIKE, actor.userId(), postId, true, created.toEpochMilli()));
		NotificationImportedEvent legacy = events.get(r2.userId() + ":null");
		assertThat(legacy).isEqualTo(new NotificationImportedEvent(legacy.eventId(), r2.userId(), NotificationType.FOLLOW,
				actor.userId(), null, false, createdLegacy.toEpochMilli()));
		assertThat(events.get(r3.userId() + ":" + postId)).satisfies(event -> {
			assertThat(event.actorUserId()).isNull();
			assertThat(event.read()).isTrue();
		});
		assertThat(events.values()).extracting(NotificationImportedEvent::eventId).doesNotContainNull();
	}

	@Test
	void aRowWithoutAnEventIdGetsTheSameDerivedIdEveryTime() throws Exception {
		AuthResponse recipient = user("exp_der_r"), actor = user("exp_der_a");
		Long postId = post(actor, "exp derived");
		long legacy = save(recipient.userId(), NotificationType.COMMENT, actor.userId(), postId, null, false,
				Instant.parse("2025-02-02T00:00:00Z"));

		runExport();
		UUID first = exported().get(recipient.userId() + ":" + postId).eventId();
		runExport();
		UUID second = exported().get(recipient.userId() + ":" + postId).eventId();

		assertThat(first).isEqualTo(second);
		assertThat(first).isEqualTo(jdbc.queryForObject("SELECT md5('monolith-notification-' || ?)::uuid", UUID.class, legacy));
	}

	@Test
	void theExportCoversEveryRowOfTheTable() throws Exception {
		AuthResponse recipient = user("exp_all_r"), actor = user("exp_all_a");
		save(recipient.userId(), NotificationType.FOLLOW, actor.userId(), null, UUID.randomUUID(), false, Instant.now());
		save(recipient.userId(), NotificationType.FOLLOW, actor.userId(), null, null, true, Instant.now());
		runExport();

		Long total = jdbc.queryForObject("SELECT count(*) FROM notifications", Long.class);
		Long exported = jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE topic = ?", Long.class, Topics.NOTIFICATION_IMPORTS);

		assertThat(exported).isEqualTo(total);
	}

}
