package com.instaklon.moderationservice;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.instaklon.events.EventTypes;
import com.instaklon.events.Topics;
import com.instaklon.events.moderation.PostReviewedEvent;
import com.instaklon.events.moderation.ReviewDecision;
import com.instaklon.events.moderation.ReviewItemSeededEvent;
import com.instaklon.events.moderation.ModerationVerdict;
import com.instaklon.events.post.PostUploadedEvent;
import com.instaklon.outbox.OutboxPublisher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** The admin review queue (ADR-0012): what it shows, which decisions are allowed, and what a decision leaves behind. */
@AutoConfigureMockMvc
class ReviewQueueTest extends ServiceTestBase {

	private static final AtomicLong IDS = new AtomicLong(50_000);
	private static final ObjectMapper JSON = new ObjectMapper();

	@DynamicPropertySource
	static void keys(DynamicPropertyRegistry registry) {
		sharedJwks(registry);
	}

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	KafkaTemplate<String, Object> kafkaTemplate;

	@MockitoSpyBean
	OutboxPublisher outboxPublisher;

	@AfterEach
	void resetFakes() {
		TestBeans.CHECKER.reset();
		reset(outboxPublisher);
	}

	private static String admin(long id) {
		return "Bearer " + Tokens.admin(KEY, String.valueOf(id));
	}

	private int call(MockHttpServletRequestBuilder request, long adminId) throws Exception {
		return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, admin(adminId))).andReturn().getResponse().getStatus();
	}

	private int act(long postId, String action, long adminId) throws Exception {
		return call(post("/api/admin/moderation/posts/" + postId + "/" + action), adminId);
	}

	private JsonNode list(String url) throws Exception {
		return JSON.readTree(mvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, admin(1))).andReturn().getResponse()
				.getContentAsString());
	}

	/** An item as scoring leaves it, written directly so tests need no Kafka round trip. */
	private long item(String status, String caption, long createdAtMillis) {
		long id = IDS.incrementAndGet();
		jdbc.update("""
				insert into review_items (post_id, author_id, author_username, caption, media_key, post_created_at, verdict, score, status)
				values (?, 7, 'ayse', ?, ?, to_timestamp(? / 1000.0), ?, 0.5, ?)
				""", id, caption, "posts/" + id + ".png", createdAtMillis, status.equals("FLAGGED") ? "FLAGGED" : "REJECTED", status);
		return id;
	}

	private long item(String status, String caption) {
		return item(status, caption, System.currentTimeMillis());
	}

	private String statusOf(long postId) {
		return jdbc.queryForObject("select status from review_items where post_id = ?", String.class, postId);
	}

	private List<Map<String, Object>> decisions(long postId) {
		return jdbc.queryForList("select admin_user_id, decision from review_decisions where post_id = ? order by id", postId);
	}

	private List<String> reviewedEvents(long postId) {
		return jdbc.queryForList("select payload from outbox_events where topic = ? and event_key = ? order by id", String.class,
				Topics.POST_REVIEWED, String.valueOf(postId));
	}

	// ---- what the queue shows ----

	@Test
	void aPostTheModelFlaggedAppearsWithWhatTheAdminPageReads() throws Exception {
		long postId = IDS.incrementAndGet();
		String key = "posts/" + UUID.randomUUID() + ".png";
		TestBeans.STORAGE.put(key, 55);
		long createdAt = 1_700_000_000_000L;
		kafkaTemplate.send(Topics.POST_UPLOADED, String.valueOf(postId),
				new PostUploadedEvent(postId, 7L, key, "ayse", "a caption", createdAt, null)).get();

		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(statusOf(postId)).isEqualTo("FLAGGED"));

		JsonNode shown = null;
		for (JsonNode node : list("/api/admin/moderation/flagged?limit=100")) {
			if (node.get("id").asLong() == postId) {
				shown = node;
			}
		}
		assertThat(shown).isNotNull();
		// The same fields as core-service's PostResponse, nothing else.
		assertThat(shown.fieldNames()).toIterable().containsExactlyInAnyOrder("id", "userId", "authorUsername", "caption", "status",
				"likeCount", "likedByMe", "commentCount", "imageUrl", "createdAt");
		assertThat(shown.get("userId").asLong()).isEqualTo(7);
		assertThat(shown.get("authorUsername").asText()).isEqualTo("ayse");
		assertThat(shown.get("caption").asText()).isEqualTo("a caption");
		assertThat(shown.get("status").asText()).isEqualTo("FLAGGED");
		assertThat(shown.get("imageUrl").asText()).isEqualTo("http://garage.test/instaklon-media/" + key + "?signature=fake");
		assertThat(java.time.Instant.parse(shown.get("createdAt").asText()).toEpochMilli()).isEqualTo(createdAt);
	}

	@Test
	void aSafePostNeverEntersTheQueueAndARejectedOneIsOnlyInTheRejectedList() throws Exception {
		long safe = IDS.incrementAndGet();
		long rejected = IDS.incrementAndGet();
		TestBeans.STORAGE.put("posts/s" + safe, 5);
		TestBeans.STORAGE.put("posts/r" + rejected, 95);
		kafkaTemplate.send(Topics.POST_UPLOADED, String.valueOf(safe), new PostUploadedEvent(safe, 7L, "posts/s" + safe, "ayse", "safe", 1L, null)).get();
		kafkaTemplate.send(Topics.POST_UPLOADED, String.valueOf(rejected), new PostUploadedEvent(rejected, 7L, "posts/r" + rejected, "ayse", "bad", 1L, null)).get();

		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(statusOf(rejected)).isEqualTo("REJECTED"));

		assertThat(jdbc.queryForObject("select count(*) from review_items where post_id = ?", Integer.class, safe)).isZero();
		assertThat(list("/api/admin/moderation/flagged?limit=100").findValuesAsText("id")).doesNotContain(String.valueOf(rejected));
		assertThat(list("/api/admin/moderation/rejected?limit=100").findValuesAsText("id")).contains(String.valueOf(rejected));
	}

	@Test
	void theQueueIsOldestFirstAndTheCountMatchesIt() throws Exception {
		long newer = item("FLAGGED", "q newer", 2_000_000_000_000L);
		long older = item("FLAGGED", "q older", 1_000_000_000_000L);
		item("REJECTED", "q rejected");
		long before = JSON.readTree(mvc.perform(get("/api/admin/moderation/flagged/count").header(HttpHeaders.AUTHORIZATION, admin(1)))
				.andReturn().getResponse().getContentAsString()).get("count").asLong();

		List<Long> ids = list("/api/admin/moderation/flagged?limit=100").findValues("id").stream().map(JsonNode::asLong).toList();

		assertThat(ids.indexOf(older)).isGreaterThanOrEqualTo(0).isLessThan(ids.indexOf(newer));
		assertThat(before).isEqualTo(ids.size());
	}

	@Test
	void theRejectedListIsNewestFirstAndPagesWithTheCursorAndTheLimitIsClamped() throws Exception {
		long first = item("REJECTED", "p first");
		long second = item("REJECTED", "p second");
		long third = item("REJECTED", "p third");

		assertThat(list("/api/admin/moderation/rejected?limit=100").findValues("id").stream().map(JsonNode::asLong).filter(id -> id >= first).toList())
				.containsExactly(third, second, first);
		assertThat(list("/api/admin/moderation/rejected?limit=1&before=" + (third + 1)).findValues("id").get(0).asLong()).isEqualTo(third);
		assertThat(list("/api/admin/moderation/rejected?limit=1&before=" + third).findValues("id").get(0).asLong()).isEqualTo(second);
		assertThat(list("/api/admin/moderation/rejected?limit=1&before=" + second).findValues("id").get(0).asLong()).isEqualTo(first);
		assertThat(list("/api/admin/moderation/rejected?limit=0")).as("0 is pulled up to 1").hasSize(1);
		assertThat(list("/api/admin/moderation/rejected?limit=-5")).hasSize(1);
	}

	// ---- decisions ----

	@Test
	void approvingLeavesOneDecisionAndOneAnnouncementAndTakesThePostOutOfTheQueue() throws Exception {
		long postId = item("FLAGGED", "d approve");

		assertThat(act(postId, "approve", 42)).isEqualTo(204);

		assertThat(statusOf(postId)).isEqualTo("PUBLISHED");
		assertThat(decisions(postId)).singleElement().satisfies(row -> {
			assertThat(row.get("admin_user_id")).isEqualTo(42L);
			assertThat(row.get("decision")).isEqualTo("APPROVED");
		});
		PostReviewedEvent event = JSON.readValue(reviewedEvents(postId).get(0), PostReviewedEvent.class);
		assertThat(event.postId()).isEqualTo(postId);
		assertThat(event.decision()).isEqualTo(ReviewDecision.APPROVED);
		assertThat(event.adminId()).isEqualTo(42L);
		assertThat(event.decidedAtMillis()).isCloseTo(System.currentTimeMillis(), org.assertj.core.data.Offset.offset(60_000L));
		assertThat(jdbc.queryForObject("select payload_type from outbox_events where topic = ? and event_key = ?", String.class,
				Topics.POST_REVIEWED, String.valueOf(postId))).isEqualTo(EventTypes.POST_REVIEWED);
		assertThat(list("/api/admin/moderation/flagged?limit=100").findValuesAsText("id")).doesNotContain(String.valueOf(postId));
	}

	@Test
	void rejectingThenRestoringWorksAndEachStepIsRecordedWithTheAdminWhoDidIt() throws Exception {
		long postId = item("FLAGGED", "d reject");

		assertThat(act(postId, "reject", 1)).isEqualTo(204);
		assertThat(list("/api/admin/moderation/rejected?limit=100").findValuesAsText("id")).contains(String.valueOf(postId));
		assertThat(act(postId, "restore", 2)).isEqualTo(204);

		assertThat(statusOf(postId)).isEqualTo("PUBLISHED");
		assertThat(decisions(postId)).extracting(row -> row.get("decision")).containsExactly("REJECTED", "RESTORED");
		assertThat(decisions(postId)).extracting(row -> row.get("admin_user_id")).containsExactly(1L, 2L);
		assertThat(reviewedEvents(postId)).hasSize(2);
		assertThat(list("/api/admin/moderation/rejected?limit=100").findValuesAsText("id")).doesNotContain(String.valueOf(postId));
	}

	@Test
	void aModelRejectedPostCanBeRestoredToo() throws Exception {
		long postId = item("REJECTED", "d model rejected");

		assertThat(act(postId, "restore", 3)).isEqualTo(204);

		assertThat(statusOf(postId)).isEqualTo("PUBLISHED");
	}

	@Test
	void aDecisionThatDoesNotStartFromThePostsStateIsAConflictAndLeavesNothingBehind() throws Exception {
		long flagged = item("FLAGGED", "w flagged");
		long rejected = item("REJECTED", "w rejected");
		long published = item("FLAGGED", "w published");
		assertThat(act(published, "approve", 1)).isEqualTo(204);

		assertThat(act(flagged, "restore", 1)).isEqualTo(409);
		assertThat(act(rejected, "approve", 1)).isEqualTo(409);
		assertThat(act(rejected, "reject", 1)).isEqualTo(409);
		assertThat(act(published, "approve", 1)).as("a decision, once made, is final").isEqualTo(409);
		assertThat(act(published, "reject", 1)).isEqualTo(409);
		assertThat(act(published, "restore", 1)).isEqualTo(409);

		assertThat(statusOf(flagged)).isEqualTo("FLAGGED");
		assertThat(statusOf(rejected)).isEqualTo("REJECTED");
		assertThat(decisions(flagged)).isEmpty();
		assertThat(decisions(rejected)).isEmpty();
		assertThat(decisions(published)).hasSize(1);
		assertThat(reviewedEvents(published)).as("the repeated decision announced nothing").hasSize(1);
	}

	@Test
	void aPostTheReviewHasNeverSeenIsNotFound() throws Exception {
		for (String action : new String[] { "approve", "reject", "restore" }) {
			assertThat(act(999_999_999L, action, 1)).isEqualTo(404);
		}
	}

	@Test
	void theDecisionAndItsAnnouncementAreCommittedTogetherOrNotAtAll() throws Exception {
		long postId = item("FLAGGED", "d rollback");
		doThrow(new IllegalStateException("outbox down")).when(outboxPublisher).publish(eq(Topics.POST_REVIEWED), any(), any());

		assertThatThrownBy(() -> act(postId, "approve", 1)).hasRootCauseInstanceOf(IllegalStateException.class);

		assertThat(statusOf(postId)).as("the state change was rolled back with the failed announcement").isEqualTo("FLAGGED");
		assertThat(decisions(postId)).isEmpty();
		assertThat(reviewedEvents(postId)).isEmpty();
	}

	@Test
	void twoAdminsDecidingTogetherCannotBothWin() throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			for (int round = 0; round < 5; round++) {
				long postId = item("FLAGGED", "d race " + round);
				CountDownLatch go = new CountDownLatch(1);
				Callable<Integer> approve = () -> {
					go.await();
					return act(postId, "approve", 1);
				};
				Callable<Integer> reject = () -> {
					go.await();
					return act(postId, "reject", 2);
				};
				Future<Integer> a = pool.submit(approve);
				Future<Integer> b = pool.submit(reject);
				go.countDown();

				assertThat(List.of(a.get(), b.get())).as("round " + round).containsExactlyInAnyOrder(204, 409);
				assertThat(decisions(postId)).as("one decision in round " + round).hasSize(1);
				assertThat(reviewedEvents(postId)).hasSize(1);
			}
		}
		finally {
			pool.shutdownNow();
		}
	}

	// ---- items that come from core-service ----

	private void seed(long postId, ModerationVerdict verdict, String caption) throws Exception {
		kafkaTemplate.send(Topics.REVIEW_ITEM_SEEDED, String.valueOf(postId),
				new ReviewItemSeededEvent(postId, 7L, "ayse", caption, "posts/" + postId + ".png", 1_700_000_000_000L, verdict)).get();
	}

	@Test
	void seededPostsJoinTheQueueAndTheRejectedListAndCanBeDecided() throws Exception {
		long flagged = IDS.incrementAndGet();
		long rejected = IDS.incrementAndGet();

		seed(flagged, ModerationVerdict.FLAGGED, "seeded flagged");
		seed(rejected, ModerationVerdict.REJECTED, "seeded rejected");

		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
			assertThat(list("/api/admin/moderation/flagged?limit=100").findValuesAsText("id")).contains(String.valueOf(flagged));
			assertThat(list("/api/admin/moderation/rejected?limit=100").findValuesAsText("id")).contains(String.valueOf(rejected));
		});
		assertThat(act(flagged, "approve", 1)).isEqualTo(204);
		assertThat(act(rejected, "restore", 1)).isEqualTo(204);
	}

	@Test
	void seedingIsIdempotentAndNeverOverwritesWhatTheReviewAlreadyKnows() throws Exception {
		long postId = item("FLAGGED", "kept as scored");
		assertThat(act(postId, "approve", 1)).isEqualTo(204);

		seed(postId, ModerationVerdict.FLAGGED, "seed must not win");
		seed(postId, ModerationVerdict.REJECTED, "seed must not win either");
		long marker = IDS.incrementAndGet();
		seed(marker, ModerationVerdict.FLAGGED, "marker");
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(jdbc.queryForObject(
				"select count(*) from review_items where post_id = ?", Integer.class, marker)).isEqualTo(1));

		assertThat(statusOf(postId)).as("a decided post is not put back into the queue").isEqualTo("PUBLISHED");
		assertThat(jdbc.queryForObject("select caption from review_items where post_id = ?", String.class, postId)).isEqualTo("kept as scored");
		assertThat(jdbc.queryForObject("select count(*) from review_items where post_id = ?", Integer.class, postId)).isEqualTo(1);
	}

	@Test
	void aSeedMessageDeliveredTwiceMakesOneItem() throws Exception {
		long postId = IDS.incrementAndGet();
		long marker = IDS.incrementAndGet();

		seed(postId, ModerationVerdict.FLAGGED, "twice");
		seed(postId, ModerationVerdict.FLAGGED, "twice");
		seed(marker, ModerationVerdict.FLAGGED, "marker");
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(jdbc.queryForObject(
				"select count(*) from review_items where post_id = ?", Integer.class, marker)).isEqualTo(1));

		assertThat(jdbc.queryForObject("select count(*) from review_items where post_id = ?", Integer.class, postId)).isEqualTo(1);
	}

	@Test
	void aResultFromBeforeTheQueueExistedGetsItsItemWhenTheQuestionIsAskedAgain() throws Exception {
		long postId = IDS.incrementAndGet();
		jdbc.update("insert into moderation_results (post_id, author_id, media_key, score, verdict) values (?, 7, ?, 0.55, 'FLAGGED')",
				postId, "posts/old.png");

		kafkaTemplate.send(Topics.POST_UPLOADED, String.valueOf(postId),
				new PostUploadedEvent(postId, 7L, "posts/old.png", "ayse", "old but flagged", 1_700_000_000_000L, null)).get();

		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(statusOf(postId)).isEqualTo("FLAGGED"));
		assertThat(TestBeans.CHECKER.calls.get()).as("answered from the stored result, no model call").isZero();
	}

}
