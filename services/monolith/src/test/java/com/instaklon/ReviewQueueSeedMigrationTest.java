package com.instaklon;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.instaklon.events.Topics;
import com.instaklon.events.moderation.ModerationVerdict;
import com.instaklon.events.moderation.ReviewItemSeededEvent;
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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V20 queues every FLAGGED and REJECTED post for moderation-service's review queue (ADR-0012). Flyway has already run it
 * on an empty database, so the script is run again here, against posts that exist now.
 */
class ReviewQueueSeedMigrationTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	PostRepository postRepository;

	@Autowired
	JdbcTemplate jdbc;

	private Post post(AuthResponse author, PostStatus status, String caption) {
		return postRepository.save(Post.builder().userId(author.userId()).caption(caption).status(status)
				.mediaKey("m/" + java.util.UUID.randomUUID() + "/" + caption).thumbnailKey("t/" + caption).build());
	}

	@Test
	void onlyFlaggedAndRejectedPostsAreQueuedWithWhatTheQueueShows() throws Exception {
		AuthResponse author = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("seed_author", "seed_author@example.com", "password123"), AuthResponse.class).getBody();
		Post flagged = post(author, PostStatus.FLAGGED, "seed \"flagged\" ü\n2nd line");
		Post rejected = post(author, PostStatus.REJECTED, "seed rejected");
		Post published = post(author, PostStatus.PUBLISHED, "seed published");
		Post pending = post(author, PostStatus.PENDING, "seed pending");
		jdbc.update("DELETE FROM outbox_events WHERE topic = ?", Topics.REVIEW_ITEM_SEEDED);

		String script = new String(new ClassPathResource("db/migration/V20__seed_review_queue_in_moderation_service.sql")
				.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		jdbc.execute(script);

		List<Map<String, Object>> rows = jdbc.queryForList(
				"SELECT event_key, payload_type, payload FROM outbox_events WHERE topic = ?", Topics.REVIEW_ITEM_SEEDED);
		assertThat(rows).extracting(row -> row.get("event_key")).contains(flagged.getId().toString(), rejected.getId().toString())
				.doesNotContain(published.getId().toString(), pending.getId().toString());
		assertThat(rows).extracting(row -> row.get("payload_type")).containsOnly("review-item-seeded");

		ReviewItemSeededEvent event = new ObjectMapper().readValue(
				(String) rows.stream().filter(row -> row.get("event_key").equals(flagged.getId().toString())).findFirst().orElseThrow()
						.get("payload"), ReviewItemSeededEvent.class);
		assertThat(event).isEqualTo(new ReviewItemSeededEvent(flagged.getId(), author.userId(), "seed_author",
				"seed \"flagged\" ü\n2nd line", flagged.getMediaKey(),
				postRepository.findById(flagged.getId()).orElseThrow().getCreatedAt().toEpochMilli(), ModerationVerdict.FLAGGED));
	}

}
