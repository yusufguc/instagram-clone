package com.instaklon.notificationservice;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * The frontend's types are generated from the monolith's NotificationResponse and UnreadCountResponse, so the service
 * must write the same JSON: field names, order, types, and no null fields. The same literals are asserted against the
 * monolith in its NotificationJsonShapeTest; if one side changes, the other test fails until both agree again.
 */
@AutoConfigureMockMvc
class NotificationJsonContractTest extends ServiceTestBase {

	@DynamicPropertySource
	static void keys(DynamicPropertyRegistry registry) {
		sharedJwks(registry);
	}

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	private long insert(long recipient, String type, Long actor, Long post, boolean read) {
		return jdbc.queryForObject("INSERT INTO notifications (recipient_user_id, type, actor_user_id, post_id, read, created_at)"
				+ " VALUES (?, ?, ?, ?, ?, '2026-03-04T05:06:07.891Z') RETURNING id", Long.class, recipient, type, actor, post, read);
	}

	@Test
	void aNotificationIsWrittenWithTheMonolithsFieldsAndOmitsWhatIsNull() throws Exception {
		long me = 900_001;
		long actor = 900_002;
		jdbc.update("INSERT INTO user_names (user_id, username) VALUES (?, 'ayse') ON CONFLICT DO NOTHING", actor);
		long rejected = insert(me, "POST_REJECTED", null, 9L, true);
		long follow = insert(me, "FOLLOW", actor, null, true);
		long like = insert(me, "LIKE", actor, 9L, false);

		String json = mvc.perform(get("/api/notifications").header(HttpHeaders.AUTHORIZATION, "Bearer " + Tokens.valid(KEY, "" + me)))
				.andReturn().getResponse().getContentAsString();

		assertThat(json).isEqualTo("["
				+ "{\"id\":" + like + ",\"type\":\"LIKE\",\"actorUserId\":" + actor + ",\"actorUsername\":\"ayse\",\"postId\":9,\"read\":false,\"createdAt\":\"2026-03-04T05:06:07.891Z\"},"
				+ "{\"id\":" + follow + ",\"type\":\"FOLLOW\",\"actorUserId\":" + actor + ",\"actorUsername\":\"ayse\",\"read\":true,\"createdAt\":\"2026-03-04T05:06:07.891Z\"},"
				+ "{\"id\":" + rejected + ",\"type\":\"POST_REJECTED\",\"postId\":9,\"read\":true,\"createdAt\":\"2026-03-04T05:06:07.891Z\"}]");
	}

	@Test
	void theUnreadCountIsAnObjectWithANumber() throws Exception {
		long me = 900_010;
		insert(me, "FOLLOW", 1L, null, false);

		String json = mvc.perform(get("/api/notifications/unread-count").header(HttpHeaders.AUTHORIZATION, "Bearer " + Tokens.valid(KEY, "" + me)))
				.andReturn().getResponse().getContentAsString();

		assertThat(json).isEqualTo("{\"count\":1}");
	}

}
