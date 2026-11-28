package com.instaklon;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.instaklon.events.Topics;
import com.instaklon.events.media.MediaImportedEvent;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V23 exports every post that has a photo to media-service (ADR-0014, step 2). Flyway has already run it on an empty
 * database, so the script is run again here, against posts that exist now.
 */
class MediaExportMigrationTest extends IntegrationTestBase {

	private static final ObjectMapper JSON = new ObjectMapper();

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	PostRepository posts;

	@Autowired
	JdbcTemplate jdbc;

	private AuthResponse user(String name) {
		return restTemplate.postForEntity("/api/auth/register", new RegisterRequest(name, name + "@example.com", "password123"),
				AuthResponse.class).getBody();
	}

	private Post post(AuthResponse author, String caption, String mediaKey, String thumbnailKey) {
		return posts.save(Post.builder().userId(author.userId()).caption(caption).status(PostStatus.PUBLISHED)
				.mediaKey(mediaKey).thumbnailKey(thumbnailKey).build());
	}

	private void runExport() throws Exception {
		jdbc.update("DELETE FROM outbox_events WHERE topic = ?", Topics.MEDIA_IMPORTS);
		jdbc.execute(new String(new ClassPathResource("db/migration/V23__export_media_to_media_service.sql")
				.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
	}

	private Map<String, MediaImportedEvent> exported() throws Exception {
		List<Map<String, Object>> rows = jdbc.queryForList(
				"SELECT event_key, payload_type, payload FROM outbox_events WHERE topic = ?", Topics.MEDIA_IMPORTS);
		assertThat(rows).extracting(row -> row.get("payload_type")).containsOnly("media-imported");
		Map<String, MediaImportedEvent> byKey = new java.util.HashMap<>();
		for (Map<String, Object> row : rows) {
			MediaImportedEvent event = JSON.readValue((String) row.get("payload"), MediaImportedEvent.class);
			assertThat(row.get("event_key")).as("key is the owner").isEqualTo(event.ownerUserId().toString());
			byKey.put(event.mediaKey(), event);
		}
		return byKey;
	}

	@Test
	void everyPostWithAPhotoIsExportedWithItsOwnerThumbnailAndCreatedAt() throws Exception {
		AuthResponse a = user("mexp_a"), b = user("mexp_b");
		String keyOne = "m/mexp-" + UUID.randomUUID(), keyTwo = "m/mexp-" + UUID.randomUUID();
		Post withThumb = post(a, "one", keyOne, "t/mexp-one");
		Post noThumb = post(b, "two", keyTwo, null);
		runExport();

		Map<String, MediaImportedEvent> events = exported();

		assertThat(events.get(keyOne)).isEqualTo(new MediaImportedEvent(keyOne, "t/mexp-one", a.userId(),
				withThumb.getId(), withThumb.getCreatedAt().toEpochMilli()));
		assertThat(events.get(keyTwo)).isEqualTo(new MediaImportedEvent(keyTwo, null, b.userId(),
				noThumb.getId(), noThumb.getCreatedAt().toEpochMilli()));
	}

	@Test
	void aPostWithoutAPhotoIsNotExported() throws Exception {
		AuthResponse a = user("mexp_nophoto");
		Post bare = posts.save(Post.builder().userId(a.userId()).caption("no photo").status(PostStatus.PUBLISHED).build());
		runExport();

		assertThat(exported().values()).extracting(MediaImportedEvent::postId).doesNotContain(bare.getId());
	}

	@Test
	void exactlyOneOutboxRowPerPostWithAMediaKeyAndRunningItAgainAddsNothingNew() throws Exception {
		AuthResponse a = user("mexp_count");
		post(a, "x", "m/mexp-" + UUID.randomUUID(), "t/mexp-x");
		post(a, "y", "m/mexp-" + UUID.randomUUID(), null);
		runExport();

		Long posts = jdbc.queryForObject("SELECT count(*) FROM posts WHERE media_key IS NOT NULL", Long.class);
		Long rows = jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE topic = ?", Long.class, Topics.MEDIA_IMPORTS);
		Long again;
		jdbc.execute(new String(new ClassPathResource("db/migration/V23__export_media_to_media_service.sql").getInputStream().readAllBytes(),
				StandardCharsets.UTF_8));
		again = jdbc.queryForObject("SELECT count(DISTINCT payload) FROM outbox_events WHERE topic = ?", Long.class, Topics.MEDIA_IMPORTS);

		assertThat(rows).isEqualTo(posts);
		assertThat(again).as("a second run repeats the same payloads, which the service stores once").isEqualTo(posts);
	}

}
