package com.instaklon.moderationservice;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.grpc.Status;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * The admin review queue's images come from media-service in one GetSignedUrls call per page, and the queue is still
 * answered, without images, when media-service is down, too slow, or its circuit is open (ADR-0014).
 */
@AutoConfigureMockMvc
class MediaServiceAdminQueueTest extends ServiceTestBase {

	private static final AtomicLong IDS = new AtomicLong(400_000);
	private static final ObjectMapper JSON = new ObjectMapper();

	@DynamicPropertySource
	static void keys(DynamicPropertyRegistry registry) {
		sharedJwks(registry);
	}

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	MockMvc mvc;

	// ---- the admin queue ----

	private JsonNode flagged(int limit) throws Exception {
		var response = mvc.perform(get("/api/admin/moderation/flagged?limit=" + limit).header(HttpHeaders.AUTHORIZATION,
				"Bearer " + Tokens.admin(KEY, "1"))).andReturn().getResponse();
		assertThat(response.getStatus()).isEqualTo(200);
		return JSON.readTree(response.getContentAsString());
	}

	/** The oldest flagged items the queue can have, so a page of this many shows exactly these. */
	private List<Long> insertFlagged(int count) {
		List<Long> ids = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			long id = IDS.incrementAndGet();
			ids.add(id);
			jdbc.update("""
					insert into review_items (post_id, author_id, author_username, caption, media_key, post_created_at, verdict, score, status)
					values (?, 7, 'ayse', 'queue', ?, to_timestamp(?), 'FLAGGED', 0.5, 'FLAGGED')
					""", id, "posts/" + id + ".png", i + 1);
		}
		return ids;
	}

	private void remove(List<Long> ids) {
		ids.forEach(id -> jdbc.update("delete from review_items where post_id = ?", id));
	}

	@Test
	void aPageOfTwentyRowsMakesOneSignedUrlsCall() throws Exception {
		List<Long> ids = insertFlagged(20);
		try {
			JsonNode page = flagged(20);

			assertThat(page).hasSize(20);
			assertThat(TestBeans.STORAGE.signedUrlsCalls.get()).isEqualTo(1);
			assertThat(TestBeans.STORAGE.signedUrlsKeyCounts).containsExactly(20);
			for (JsonNode shown : page) {
				assertThat(shown.get("imageUrl").asText()).isEqualTo(FakeMediaServer.urlFor("posts/" + shown.get("id").asLong() + ".png"));
			}
		}
		finally {
			remove(ids);
		}
	}

	@Test
	void theQueueAnswers200WithoutImagesWhenMediaServiceIsDown() throws Exception {
		List<Long> ids = insertFlagged(3);
		try {
			TestBeans.STORAGE.failWith = Status.UNAVAILABLE;

			JsonNode page = flagged(3);

			assertThat(page).hasSize(3);
			for (JsonNode shown : page) {
				assertThat(shown.has("imageUrl")).isFalse();
				assertThat(shown.get("caption").asText()).isEqualTo("queue");
			}
		}
		finally {
			remove(ids);
		}
	}

	@Test
	void theQueueAnswers200WithoutImagesAndWithoutAnyCallWhenTheCircuitIsOpen() throws Exception {
		List<Long> ids = insertFlagged(3);
		try {
			mediaClient.signedUrlsBreaker().transitionToOpenState();

			JsonNode page = flagged(3);

			assertThat(page).hasSize(3);
			assertThat(page.findValues("imageUrl")).isEmpty();
			assertThat(TestBeans.STORAGE.signedUrlsCalls.get()).isZero();
		}
		finally {
			remove(ids);
		}
	}

	@Test
	void theQueueAnswers200WithoutImagesWhenMediaServiceIsTooSlow() throws Exception {
		List<Long> ids = insertFlagged(3);
		try {
			// The test deadline for signed addresses is 1 s.
			TestBeans.STORAGE.delayMillis = 2000;

			JsonNode page = flagged(3);

			assertThat(page).hasSize(3);
			assertThat(page.findValues("imageUrl")).isEmpty();
		}
		finally {
			remove(ids);
		}
	}

}
