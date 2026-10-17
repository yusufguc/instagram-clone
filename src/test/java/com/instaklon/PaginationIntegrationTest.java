package com.instaklon;

import com.instaklon.engagement.Comment;
import com.instaklon.engagement.CommentRepository;
import com.instaklon.engagement.dto.CommentResponse;
import com.instaklon.follow.dto.FollowListEntryResponse;
import com.instaklon.follow.dto.FollowResponse;
import com.instaklon.notification.dto.NotificationResponse;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import com.instaklon.user.dto.UpdatePrivacyRequest;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Walking a list page by page with a "before this id" cursor: every item exactly once, in order,
 * even when new items arrive while walking. Also the bounds on {@code limit}.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@ActiveProfiles("test")
class PaginationIntegrationTest {

	@Container
	@ServiceConnection
	static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

	@Container
	@ServiceConnection
	static KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.0"));

	@Container
	@ServiceConnection("redis")
	static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
			.withExposedPorts(6379);

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	PostRepository postRepository;

	@Autowired
	CommentRepository commentRepository;

	private AuthResponse register(String username) {
		return restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest(username, username + "@example.com", "password123"), AuthResponse.class).getBody();
	}

	private <B> HttpEntity<B> as(AuthResponse who, B body) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(who.accessToken());
		return new HttpEntity<>(body, headers);
	}

	private HttpEntity<Void> as(AuthResponse who) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(who.accessToken());
		return new HttpEntity<>(null, headers);
	}

	private void follow(AuthResponse follower, AuthResponse target) {
		restTemplate.exchange("/api/users/" + target.userId() + "/follow", HttpMethod.POST, as(follower), FollowResponse.class);
	}

	private Post post(AuthResponse author, PostStatus status, String caption) {
		return postRepository.save(Post.builder().userId(author.userId()).caption(caption).status(status).build());
	}

	private List<PostResponse> posts(AuthResponse who, String url) {
		return Arrays.asList(restTemplate.exchange(url, HttpMethod.GET, as(who), PostResponse[].class).getBody());
	}

	private List<Long> ids(List<PostResponse> page) {
		return page.stream().map(PostResponse::id).toList();
	}

	/** Walks {@code base} (a url with a query string already started) page by page and returns every page. */
	private List<List<Long>> walk(AuthResponse who, String base, int pageSize) {
		List<List<Long>> pages = new ArrayList<>();
		Long before = null;
		for (int guard = 0; guard < 50; guard++) {
			List<Long> page = ids(posts(who, base + "limit=" + pageSize + (before == null ? "" : "&before=" + before)));
			if (page.isEmpty()) {
				break;
			}
			pages.add(page);
			before = page.get(page.size() - 1);
		}
		return pages;
	}

	@Test
	void theFeedCanBeWalkedPageByPageWithEveryPostExactlyOnceNewestFirst() {
		AuthResponse viewer = register("pg1_viewer");
		AuthResponse a = register("pg1_a");
		AuthResponse b = register("pg1_b");
		AuthResponse stranger = register("pg1_stranger");
		follow(viewer, a);
		follow(viewer, b);
		List<Long> expected = new ArrayList<>();
		for (int i = 0; i < 7; i++) {
			expected.add(post(i % 2 == 0 ? a : b, PostStatus.PUBLISHED, "feed " + i).getId());
		}
		post(a, PostStatus.PENDING, "not published");
		post(stranger, PostStatus.PUBLISHED, "not followed");
		java.util.Collections.reverse(expected);

		List<List<Long>> pages = walk(viewer, "/api/feed?", 3);

		assertThat(pages).hasSize(3);
		assertThat(pages.get(0)).hasSize(3);
		assertThat(pages.get(2)).hasSize(1);
		assertThat(pages.stream().flatMap(List::stream).toList()).containsExactlyElementsOf(expected);
	}

	@Test
	void newPostsArrivingWhileWalkingDoNotRepeatOrSkipAnything() {
		AuthResponse viewer = register("pg2_viewer");
		AuthResponse author = register("pg2_author");
		follow(viewer, author);
		List<Long> original = new ArrayList<>();
		for (int i = 0; i < 5; i++) {
			original.add(post(author, PostStatus.PUBLISHED, "orig " + i).getId());
		}
		java.util.Collections.reverse(original);

		List<Long> firstPage = ids(posts(viewer, "/api/feed?limit=2"));
		post(author, PostStatus.PUBLISHED, "arrived meanwhile");
		post(author, PostStatus.PUBLISHED, "arrived meanwhile 2");
		List<Long> secondPage = ids(posts(viewer, "/api/feed?limit=2&before=" + firstPage.get(1)));
		List<Long> thirdPage = ids(posts(viewer, "/api/feed?limit=2&before=" + secondPage.get(1)));

		assertThat(firstPage).isEqualTo(original.subList(0, 2));
		assertThat(secondPage).isEqualTo(original.subList(2, 4));
		assertThat(thirdPage).isEqualTo(original.subList(4, 5));
	}

	@Test
	void aProfilesPostsPageTheSameWayAndHideWhatTheViewerMayNotSee() {
		AuthResponse owner = register("pg3_owner");
		AuthResponse visitor = register("pg3_visitor");
		List<Long> published = new ArrayList<>();
		List<Long> all = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			PostStatus status = i % 3 == 2 ? PostStatus.FLAGGED : PostStatus.PUBLISHED;
			Long id = post(owner, status, "profile " + i).getId();
			all.add(id);
			if (status == PostStatus.PUBLISHED) {
				published.add(id);
			}
		}
		java.util.Collections.reverse(all);
		java.util.Collections.reverse(published);
		String base = "/api/users/" + owner.userId() + "/posts?";

		assertThat(walk(owner, base, 4).stream().flatMap(List::stream).toList()).containsExactlyElementsOf(all);
		List<List<Long>> seenByVisitor = walk(visitor, base, 3);
		assertThat(seenByVisitor.stream().flatMap(List::stream).toList()).containsExactlyElementsOf(published);
		assertThat(seenByVisitor.get(0)).hasSize(3);
	}

	@Test
	void notificationsPageNewestFirstToo() {
		AuthResponse owner = register("pg4_owner");
		List<AuthResponse> fans = new ArrayList<>();
		for (int i = 0; i < 5; i++) {
			AuthResponse fan = register("pg4_fan" + i);
			fans.add(fan);
			follow(fan, owner);
			int expected = i + 1;
			Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(notifications(owner, "").size()).isEqualTo(expected));
		}
		List<Long> newestFirst = notifications(owner, "").stream().map(NotificationResponse::actorUserId).toList();
		assertThat(newestFirst).containsExactly(fans.get(4).userId(), fans.get(3).userId(), fans.get(2).userId(),
				fans.get(1).userId(), fans.get(0).userId());

		List<NotificationResponse> first = notifications(owner, "?limit=2");
		List<NotificationResponse> second = notifications(owner, "?limit=2&before=" + first.get(1).id());
		List<NotificationResponse> third = notifications(owner, "?limit=2&before=" + second.get(1).id());

		assertThat(first).extracting(NotificationResponse::actorUserId).containsExactly(fans.get(4).userId(), fans.get(3).userId());
		assertThat(second).extracting(NotificationResponse::actorUserId).containsExactly(fans.get(2).userId(), fans.get(1).userId());
		assertThat(third).extracting(NotificationResponse::actorUserId).containsExactly(fans.get(0).userId());
	}

	private List<NotificationResponse> notifications(AuthResponse who, String query) {
		return Arrays.asList(restTemplate.exchange("/api/notifications" + query, HttpMethod.GET, as(who),
				NotificationResponse[].class).getBody());
	}

	@Test
	void limitsAreBoundedEverywhere() {
		AuthResponse viewer = register("pg5_viewer");
		AuthResponse author = register("pg5_author");
		follow(viewer, author);
		for (int i = 0; i < 105; i++) {
			Post post = post(author, PostStatus.PUBLISHED, "bulk " + i);
			restTemplate.exchange("/api/posts/" + post.getId() + "/like", HttpMethod.POST, as(viewer), String.class);
		}

		for (String path : List.of("/api/feed", "/api/discover", "/api/users/" + author.userId() + "/posts")) {
			assertThat(posts(viewer, path + "?limit=0")).as(path + " limit=0").hasSize(1);
			assertThat(posts(viewer, path + "?limit=-7")).as(path + " limit=-7").hasSize(1);
			assertThat(posts(viewer, path + "?limit=100000").size()).as(path + " limit=100000").isLessThanOrEqualTo(100);
		}
		assertThat(posts(viewer, "/api/feed?limit=100000")).hasSize(100);
	}

	@Test
	void aBeforeThatIsNotANumberIsABadRequest() {
		AuthResponse viewer = register("pg6_viewer");

		assertThat(restTemplate.exchange("/api/feed?before=abc", HttpMethod.GET, as(viewer), String.class).getStatusCode())
				.isEqualTo(HttpStatus.BAD_REQUEST);
	}

	private Comment comment(Post post, AuthResponse author, String body) {
		return commentRepository.save(Comment.builder().postId(post.getId()).userId(author.userId()).body(body).build());
	}

	private List<CommentResponse> comments(AuthResponse who, Post post, String query) {
		return Arrays.asList(restTemplate.exchange("/api/posts/" + post.getId() + "/comments" + query, HttpMethod.GET,
				as(who), CommentResponse[].class).getBody());
	}

	private List<String> bodies(List<CommentResponse> page) {
		return page.stream().map(CommentResponse::body).toList();
	}

	@Test
	void commentsComeAsTheNewestPageOldestFirstAndPageBackwards() {
		AuthResponse author = register("pg7_author");
		AuthResponse reader = register("pg7_reader");
		Post post = post(author, PostStatus.PUBLISHED, "commented");
		List<Comment> all = new ArrayList<>();
		for (int i = 1; i <= 7; i++) {
			all.add(comment(post, reader, "c" + i));
		}

		// no parameters: everything, oldest first (as before paging existed)
		assertThat(bodies(comments(author, post, ""))).containsExactly("c1", "c2", "c3", "c4", "c5", "c6", "c7");

		List<CommentResponse> newest = comments(author, post, "?limit=3");
		assertThat(bodies(newest)).containsExactly("c5", "c6", "c7");
		List<CommentResponse> middle = comments(author, post, "?limit=3&before=" + newest.get(0).id());
		assertThat(bodies(middle)).containsExactly("c2", "c3", "c4");
		List<CommentResponse> oldest = comments(author, post, "?limit=3&before=" + middle.get(0).id());
		assertThat(bodies(oldest)).containsExactly("c1");
		assertThat(comments(author, post, "?limit=3&before=" + oldest.get(0).id())).isEmpty();
	}

	@Test
	void aCommentArrivingWhileReadingBackwardsDoesNotShiftThePages() {
		AuthResponse author = register("pg8_author");
		AuthResponse reader = register("pg8_reader");
		Post post = post(author, PostStatus.PUBLISHED, "busy");
		for (int i = 1; i <= 6; i++) {
			comment(post, reader, "c" + i);
		}
		List<CommentResponse> newest = comments(author, post, "?limit=2");
		comment(post, reader, "arrived 1");
		comment(post, reader, "arrived 2");

		List<CommentResponse> earlier = comments(author, post, "?limit=2&before=" + newest.get(0).id());
		List<CommentResponse> earliest = comments(author, post, "?limit=2&before=" + earlier.get(0).id());

		assertThat(bodies(newest)).containsExactly("c5", "c6");
		assertThat(bodies(earlier)).containsExactly("c3", "c4");
		assertThat(bodies(earliest)).containsExactly("c1", "c2");
	}

	@Test
	void theCommentLimitIsBoundedAndHiddenPostsStayHidden() {
		AuthResponse author = register("pg9_author");
		AuthResponse reader = register("pg9_reader");
		AuthResponse stranger = register("pg9_stranger");
		Post post = post(author, PostStatus.PUBLISHED, "bounded");
		for (int i = 1; i <= 105; i++) {
			comment(post, reader, "c" + i);
		}

		assertThat(bodies(comments(author, post, "?limit=0"))).containsExactly("c105");
		assertThat(bodies(comments(author, post, "?limit=-4"))).containsExactly("c105");
		List<CommentResponse> most = comments(author, post, "?limit=100000");
		assertThat(most).hasSize(100);
		assertThat(most.get(0).body()).isEqualTo("c6");
		assertThat(most.get(99).body()).isEqualTo("c105");

		Post hidden = post(author, PostStatus.FLAGGED, "hidden");
		comment(hidden, reader, "secret");
		assertThat(restTemplate.exchange("/api/posts/" + hidden.getId() + "/comments?limit=5", HttpMethod.GET, as(stranger),
				String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
	}

	private List<FollowListEntryResponse> followList(AuthResponse who, AuthResponse target, String kind, String query,
			Object... templateVars) {
		return Arrays.asList(restTemplate.exchange("/api/users/" + target.userId() + "/" + kind + query, HttpMethod.GET,
				as(who), FollowListEntryResponse[].class, templateVars).getBody());
	}

	private List<String> names(List<FollowListEntryResponse> page) {
		return page.stream().map(FollowListEntryResponse::username).toList();
	}

	private AuthResponse registerAll(String prefix, int count, List<AuthResponse> into) {
		AuthResponse last = null;
		for (int i = 1; i <= count; i++) {
			last = register(prefix + i);
			into.add(last);
		}
		return last;
	}

	@Test
	void followersComeNewestFollowFirstAndPageBackwardsExactlyOnce() {
		AuthResponse target = register("fl1_target");
		List<AuthResponse> fans = new ArrayList<>();
		registerAll("fl1_fan", 5, fans);
		for (AuthResponse fan : fans) {
			follow(fan, target); // one after another, so follow ids grow in this order
		}

		assertThat(names(followList(target, target, "followers", ""))).containsExactly(
				"fl1_fan5", "fl1_fan4", "fl1_fan3", "fl1_fan2", "fl1_fan1");

		List<FollowListEntryResponse> first = followList(target, target, "followers", "?limit=2");
		List<FollowListEntryResponse> second = followList(target, target, "followers", "?limit=2&before=" + first.get(1).followId());
		List<FollowListEntryResponse> third = followList(target, target, "followers", "?limit=2&before=" + second.get(1).followId());
		assertThat(names(first)).containsExactly("fl1_fan5", "fl1_fan4");
		assertThat(names(second)).containsExactly("fl1_fan3", "fl1_fan2");
		assertThat(names(third)).containsExactly("fl1_fan1");
		assertThat(followList(target, target, "followers", "?limit=2&before=" + third.get(0).followId())).isEmpty();
		assertThat(first.get(0).id()).isEqualTo(fans.get(4).userId());
		assertThat(first.get(0).privateAccount()).isFalse();
	}

	@Test
	void theFollowingListPagesTheSameWay() {
		AuthResponse me = register("fl2_me");
		List<AuthResponse> others = new ArrayList<>();
		registerAll("fl2_other", 4, others);
		for (AuthResponse other : others) {
			follow(me, other);
		}

		List<FollowListEntryResponse> first = followList(me, me, "following", "?limit=3");
		List<FollowListEntryResponse> second = followList(me, me, "following", "?limit=3&before=" + first.get(2).followId());

		assertThat(names(first)).containsExactly("fl2_other4", "fl2_other3", "fl2_other2");
		assertThat(names(second)).containsExactly("fl2_other1");
	}

	@Test
	void aNewFollowerArrivingMidWalkShiftsNothingAndPendingRequestsAreNotListed() {
		AuthResponse target = register("fl3_target");
		List<AuthResponse> fans = new ArrayList<>();
		registerAll("fl3_fan", 4, fans);
		for (AuthResponse fan : fans) {
			follow(fan, target);
		}
		List<FollowListEntryResponse> first = followList(target, target, "followers", "?limit=2");
		AuthResponse latecomer = register("fl3_late");
		follow(latecomer, target);

		List<FollowListEntryResponse> second = followList(target, target, "followers", "?limit=2&before=" + first.get(1).followId());

		assertThat(names(first)).containsExactly("fl3_fan4", "fl3_fan3");
		assertThat(names(second)).containsExactly("fl3_fan2", "fl3_fan1");

		AuthResponse closed = register("fl3_closed");
		restTemplate.exchange("/api/users/me/privacy", HttpMethod.PATCH, as(closed, new UpdatePrivacyRequest(true)), String.class);
		AuthResponse applicant = register("fl3_applicant");
		follow(applicant, closed); // stays pending
		assertThat(followList(closed, closed, "followers", "")).isEmpty();
	}

	@Test
	void searchingTheListIsServerSideCaseInsensitiveAndWorksWithPaging() {
		AuthResponse target = register("fl4_target");
		List<AuthResponse> fans = new ArrayList<>();
		for (String name : List.of("fl4_Anna", "fl4_bob", "fl4_annabel", "fl4_carl", "fl4_hanna")) {
			AuthResponse fan = register(name);
			fans.add(fan);
			follow(fan, target);
		}

		assertThat(names(followList(target, target, "followers", "?q=ANNA"))).containsExactly("fl4_hanna", "fl4_annabel", "fl4_Anna");
		List<FollowListEntryResponse> first = followList(target, target, "followers", "?q=anna&limit=2");
		List<FollowListEntryResponse> second = followList(target, target, "followers", "?q=anna&limit=2&before=" + first.get(1).followId());
		assertThat(names(first)).containsExactly("fl4_hanna", "fl4_annabel");
		assertThat(names(second)).containsExactly("fl4_Anna");
		assertThat(followList(target, target, "followers", "?q=")).hasSize(5);
		assertThat(followList(target, target, "followers", "?q={q}", "   ")).hasSize(5);
		assertThat(followList(target, target, "followers", "?q=nomatchatall")).isEmpty();
	}

	@Test
	void searchCharactersAreLiteralNotWildcards() {
		AuthResponse target = register("fl5_target");
		for (String name : List.of("fl5_fan", "fl5Xfan")) {
			follow(register(name), target);
		}

		// an unescaped "_" would also match "fl5Xfan", and an unescaped "%" would match everybody
		assertThat(names(followList(target, target, "followers", "?q={q}", "fl5_fan"))).containsExactly("fl5_fan");
		assertThat(followList(target, target, "followers", "?q={q}", "%")).isEmpty();
		assertThat(followList(target, target, "followers", "?q={q}", "fl5%fan")).isEmpty();
		assertThat(followList(target, target, "followers", "?q={q}", "!")).isEmpty();
		assertThat(names(followList(target, target, "followers", "?q={q}", "FL5X"))).containsExactly("fl5Xfan");
	}

	@Test
	void theFollowListKeepsItsPrivacyRuleAndItsBounds() {
		AuthResponse owner = register("fl6_owner");
		AuthResponse insider = register("fl6_insider");
		AuthResponse stranger = register("fl6_stranger");
		restTemplate.exchange("/api/users/me/privacy", HttpMethod.PATCH, as(owner, new UpdatePrivacyRequest(true)), String.class);
		FollowResponse request = restTemplate.exchange("/api/users/" + owner.userId() + "/follow", HttpMethod.POST, as(insider),
				FollowResponse.class).getBody();
		restTemplate.exchange("/api/follow-requests/" + request.id() + "/approve", HttpMethod.POST, as(owner), String.class);

		assertThat(restTemplate.exchange("/api/users/" + owner.userId() + "/followers?limit=5&q=fl6&before=999999",
				HttpMethod.GET, as(stranger), String.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
		assertThat(names(followList(insider, owner, "followers", "?q=fl6_ins"))).containsExactly("fl6_insider");

		List<AuthResponse> many = new ArrayList<>();
		registerAll("fl6_many", 105, many);
		AuthResponse star = register("fl6_star");
		for (AuthResponse fan : many) {
			follow(fan, star);
		}
		assertThat(followList(star, star, "followers", "?limit=0")).hasSize(1);
		assertThat(followList(star, star, "followers", "?limit=-3")).hasSize(1);
		assertThat(followList(star, star, "followers", "?limit=100000")).hasSize(100);
		assertThat(restTemplate.exchange("/api/users/" + star.userId() + "/followers?before=abc", HttpMethod.GET, as(star),
				String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
	}

}
