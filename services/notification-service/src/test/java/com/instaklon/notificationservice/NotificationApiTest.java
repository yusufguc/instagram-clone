package com.instaklon.notificationservice;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The four endpoints core-service used to serve, answered from this service's own tables (ADR-0013, step 3). */
@AutoConfigureMockMvc
class NotificationApiTest extends ServiceTestBase {

	private static final AtomicLong USERS = new AtomicLong(800_000);

	@DynamicPropertySource
	static void keys(DynamicPropertyRegistry registry) {
		sharedJwks(registry);
	}

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	private static String as(long user) {
		return "Bearer " + Tokens.valid(KEY, String.valueOf(user));
	}

	private static MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, long user) {
		return request.header(HttpHeaders.AUTHORIZATION, as(user));
	}

	private long insert(long recipient, String type, Long actor, Long post, boolean read) {
		return jdbc.queryForObject("INSERT INTO notifications (recipient_user_id, type, actor_user_id, post_id, read)"
				+ " VALUES (?, ?, ?, ?, ?) RETURNING id", Long.class, recipient, type, actor, post, read);
	}

	private void name(long user, String username) {
		jdbc.update("INSERT INTO user_names (user_id, username) VALUES (?, ?) ON CONFLICT (user_id) DO UPDATE SET username = EXCLUDED.username",
				user, username);
	}

	private boolean isRead(long id) {
		return jdbc.queryForObject("SELECT read FROM notifications WHERE id = ?", Boolean.class, id);
	}

	@Test
	void everyEndpointNeedsAToken() throws Exception {
		mvc.perform(get("/api/notifications")).andExpect(status().isUnauthorized()).andExpect(content().string(""));
		mvc.perform(get("/api/notifications/unread-count")).andExpect(status().isUnauthorized()).andExpect(content().string(""));
		mvc.perform(post("/api/notifications/read-all")).andExpect(status().isUnauthorized()).andExpect(content().string(""));
		mvc.perform(post("/api/notifications/1/read")).andExpect(status().isUnauthorized()).andExpect(content().string(""));
	}

	@Test
	void aBadTokenIsAnEmptyUnauthorized() throws Exception {
		for (String token : new String[] { Tokens.expired(KEY, "1"), Tokens.wrongIssuer(KEY, "1"), Tokens.unsigned("1"),
				Tokens.hs256(KEY, "1"), Tokens.valid(Tokens.newKey(), "1") }) {
			mvc.perform(get("/api/notifications").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
					.andExpect(status().isUnauthorized()).andExpect(content().string(""));
		}
	}

	@Test
	void actuatorIsNotServedOnThePublicPort() throws Exception {
		mvc.perform(get("/actuator/prometheus")).andExpect(status().isUnauthorized());
	}

	@Test
	void theListIsMineOnlyNewestFirst() throws Exception {
		long me = USERS.incrementAndGet();
		long other = USERS.incrementAndGet();
		long first = insert(me, "FOLLOW", 1L, null, false);
		long second = insert(me, "LIKE", 2L, 10L, true);
		insert(other, "FOLLOW", 3L, null, false);

		mvc.perform(auth(get("/api/notifications"), me)).andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(2))
				.andExpect(jsonPath("$[0].id").value(second)).andExpect(jsonPath("$[1].id").value(first));
	}

	@Test
	void pagingWalksBackwardsWithBeforeAndLimit() throws Exception {
		long me = USERS.incrementAndGet();
		long[] ids = new long[5];
		for (int i = 0; i < 5; i++) {
			ids[i] = insert(me, "FOLLOW", 100L + i, null, false);
		}

		mvc.perform(auth(get("/api/notifications?limit=2"), me)).andExpect(jsonPath("$.length()").value(2))
				.andExpect(jsonPath("$[0].id").value(ids[4])).andExpect(jsonPath("$[1].id").value(ids[3]));
		mvc.perform(auth(get("/api/notifications?limit=2&before=" + ids[3]), me))
				.andExpect(jsonPath("$[0].id").value(ids[2])).andExpect(jsonPath("$[1].id").value(ids[1]));
		mvc.perform(auth(get("/api/notifications?limit=2&before=" + ids[1]), me)).andExpect(jsonPath("$.length()").value(1))
				.andExpect(jsonPath("$[0].id").value(ids[0]));
		mvc.perform(auth(get("/api/notifications?before=" + ids[0]), me)).andExpect(content().json("[]"));
	}

	@Test
	void theLimitIsPulledIntoOneToHundred() throws Exception {
		long me = USERS.incrementAndGet();
		for (int i = 0; i < 3; i++) {
			insert(me, "FOLLOW", 1L, null, false);
		}

		mvc.perform(auth(get("/api/notifications?limit=0"), me)).andExpect(jsonPath("$.length()").value(1));
		mvc.perform(auth(get("/api/notifications?limit=-3"), me)).andExpect(jsonPath("$.length()").value(1));
		mvc.perform(auth(get("/api/notifications?limit=100000"), me)).andExpect(jsonPath("$.length()").value(3));
		mvc.perform(auth(get("/api/notifications?limit=abc"), me)).andExpect(status().isBadRequest());
	}

	@Test
	void theActorsUsernameComesFromTheUserNamesCopy() throws Exception {
		long me = USERS.incrementAndGet();
		long actor = USERS.incrementAndGet();
		name(actor, "ayse");
		insert(me, "FOLLOW", actor, null, false);

		mvc.perform(auth(get("/api/notifications"), me)).andExpect(jsonPath("$[0].actorUserId").value(actor))
				.andExpect(jsonPath("$[0].actorUsername").value("ayse"));

		name(actor, "ayse_new");
		mvc.perform(auth(get("/api/notifications"), me)).andExpect(jsonPath("$[0].actorUsername").value("ayse_new"));
	}

	@Test
	void anActorWithoutACopyHasNoUsernameField() throws Exception {
		long me = USERS.incrementAndGet();
		long unknownActor = USERS.incrementAndGet();
		insert(me, "FOLLOW", unknownActor, null, false);

		mvc.perform(auth(get("/api/notifications"), me)).andExpect(jsonPath("$[0].actorUserId").value(unknownActor))
				.andExpect(jsonPath("$[0].actorUsername").doesNotExist());
	}

	@Test
	void unreadCountFollowsMarkingOneAndMarkingAll() throws Exception {
		long me = USERS.incrementAndGet();
		long other = USERS.incrementAndGet();
		long one = insert(me, "FOLLOW", 1L, null, false);
		insert(me, "FOLLOW", 2L, null, false);
		insert(me, "FOLLOW", 3L, null, true);
		long othersOne = insert(other, "FOLLOW", 2L, null, false);

		mvc.perform(auth(get("/api/notifications/unread-count"), me)).andExpect(jsonPath("$.count").value(2));
		mvc.perform(auth(post("/api/notifications/" + one + "/read"), me)).andExpect(status().isNoContent()).andExpect(content().string(""));
		assertThat(isRead(one)).isTrue();
		mvc.perform(auth(get("/api/notifications/unread-count"), me)).andExpect(jsonPath("$.count").value(1));

		mvc.perform(auth(post("/api/notifications/read-all"), me)).andExpect(status().isNoContent());
		mvc.perform(auth(get("/api/notifications/unread-count"), me)).andExpect(jsonPath("$.count").value(0));
		assertThat(isRead(othersOne)).as("read-all leaves other people's notifications alone").isFalse();
	}

	@Test
	void anotherUsersNotificationCannotBeMarkedRead() throws Exception {
		long me = USERS.incrementAndGet();
		long other = USERS.incrementAndGet();
		long theirs = insert(other, "FOLLOW", 1L, null, false);

		mvc.perform(auth(post("/api/notifications/" + theirs + "/read"), me)).andExpect(status().isForbidden())
				.andExpect(jsonPath("$.error").value("not your notification: " + theirs));

		assertThat(isRead(theirs)).isFalse();
	}

	@Test
	void markingAMissingNotificationIsNotFound() throws Exception {
		mvc.perform(auth(post("/api/notifications/987654321/read"), USERS.incrementAndGet())).andExpect(status().isNotFound())
				.andExpect(jsonPath("$.error").value("notification not found: 987654321"));
	}

	@Test
	void markingOneReadShowsInTheNextListAndReadAllShowsEveryRowRead() throws Exception {
		long me = USERS.incrementAndGet();
		long first = insert(me, "FOLLOW", 1L, null, false);
		long second = insert(me, "COMMENT", 2L, 7L, false);
		long third = insert(me, "FOLLOW", 3L, null, false);

		mvc.perform(auth(get("/api/notifications"), me)).andExpect(jsonPath("$[0].read").value(false));
		mvc.perform(auth(post("/api/notifications/" + third + "/read"), me)).andExpect(status().isNoContent());
		mvc.perform(auth(get("/api/notifications"), me)).andExpect(jsonPath("$[0].id").value(third))
				.andExpect(jsonPath("$[0].read").value(true)).andExpect(jsonPath("$[1].read").value(false));

		mvc.perform(auth(post("/api/notifications/read-all"), me)).andExpect(status().isNoContent());
		mvc.perform(auth(get("/api/notifications"), me)).andExpect(jsonPath("$.length()").value(3))
				.andExpect(jsonPath("$[0].read").value(true)).andExpect(jsonPath("$[1].read").value(true))
				.andExpect(jsonPath("$[2].read").value(true));
		assertThat(isRead(first) && isRead(second)).isTrue();
	}

}
