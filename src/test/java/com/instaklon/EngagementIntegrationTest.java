package com.instaklon;

import com.instaklon.engagement.dto.CommentRequest;
import com.instaklon.engagement.dto.CommentResponse;
import com.instaklon.engagement.dto.LikeResponse;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Covers likes (with the Redis trending sorted set), comments, the
 * follow-based chronological feed, and the Discover (trending) list.
 * Unlike object storage, Redis here IS Testcontainers-managed — Spring
 * Boot auto-detects connection details for a plain redis image.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@ActiveProfiles("test")
class EngagementIntegrationTest {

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

	private AuthResponse register(String username, String email) {
		return restTemplate.postForEntity(
				"/api/auth/register", new RegisterRequest(username, email, "password123"), AuthResponse.class)
				.getBody();
	}

	private HttpHeaders authHeaders(String accessToken) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(accessToken);
		return headers;
	}

	private PostResponse createPublishedPost(String accessToken, String caption) throws Exception {
		HttpHeaders headers = authHeaders(accessToken);
		headers.setContentType(MediaType.MULTIPART_FORM_DATA);

		MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
		body.add("caption", caption);
		body.add("image", new ByteArrayResource(tinyPngBytes()) {
			@Override
			public String getFilename() {
				return "test.png";
			}
		});

		PostResponse created = restTemplate.exchange(
				"/api/posts", HttpMethod.POST, new HttpEntity<>(body, headers), PostResponse.class).getBody();

		// moderation STUB resolves almost instantly, but it's still async
		HttpHeaders getHeaders = authHeaders(accessToken);
		org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(15)).untilAsserted(() -> {
			PostResponse current = restTemplate.exchange(
					"/api/posts/" + created.id(), HttpMethod.GET, new HttpEntity<>(getHeaders), PostResponse.class)
					.getBody();
			assertThat(current.status()).isEqualTo(com.instaklon.post.PostStatus.PUBLISHED);
		});

		return created;
	}

	private byte[] tinyPngBytes() throws IOException {
		BufferedImage image = new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(image, "png", out);
		return out.toByteArray();
	}

	@Test
	void likingTwiceIsRejectedAndUnlikeRemovesIt() throws Exception {
		AuthResponse author = register("eng_author", "eng_author@example.com");
		AuthResponse liker = register("eng_liker", "eng_liker@example.com");
		PostResponse post = createPublishedPost(author.accessToken(), "likeable post");

		ResponseEntity<LikeResponse> likeResponse = restTemplate.exchange(
				"/api/posts/" + post.id() + "/like", HttpMethod.POST,
				new HttpEntity<>(authHeaders(liker.accessToken())), LikeResponse.class);
		assertThat(likeResponse.getBody().liked()).isTrue();
		assertThat(likeResponse.getBody().likeCount()).isEqualTo(1);

		ResponseEntity<String> secondLike = restTemplate.exchange(
				"/api/posts/" + post.id() + "/like", HttpMethod.POST,
				new HttpEntity<>(authHeaders(liker.accessToken())), String.class);
		assertThat(secondLike.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

		ResponseEntity<LikeResponse> unlikeResponse = restTemplate.exchange(
				"/api/posts/" + post.id() + "/like", HttpMethod.DELETE,
				new HttpEntity<>(authHeaders(liker.accessToken())), LikeResponse.class);
		assertThat(unlikeResponse.getBody().liked()).isFalse();
		assertThat(unlikeResponse.getBody().likeCount()).isEqualTo(0);
	}

	@Test
	void commentsCanBeAddedAndListed() throws Exception {
		AuthResponse author = register("eng_author2", "eng_author2@example.com");
		AuthResponse commenter = register("eng_commenter", "eng_commenter@example.com");
		PostResponse post = createPublishedPost(author.accessToken(), "commentable post");

		restTemplate.exchange("/api/posts/" + post.id() + "/comments", HttpMethod.POST,
				new HttpEntity<>(new CommentRequest("nice shot!"), authHeaders(commenter.accessToken())),
				CommentResponse.class);

		ResponseEntity<CommentResponse[]> comments = restTemplate.exchange(
				"/api/posts/" + post.id() + "/comments", HttpMethod.GET,
				new HttpEntity<>(authHeaders(author.accessToken())), CommentResponse[].class);
		assertThat(comments.getBody()).hasSize(1);
		assertThat(comments.getBody()[0].body()).isEqualTo("nice shot!");
		assertThat(comments.getBody()[0].authorUsername()).isEqualTo("eng_commenter");
	}

	@Test
	void feedShowsFollowedUsersPostsAndDiscoverShowsTrending() throws Exception {
		AuthResponse follower = register("eng_follower", "eng_follower@example.com");
		AuthResponse followee = register("eng_followee", "eng_followee@example.com");
		AuthResponse liker = register("eng_liker2", "eng_liker2@example.com");

		PostResponse post = createPublishedPost(followee.accessToken(), "feed post");

		// empty feed before following
		ResponseEntity<PostResponse[]> emptyFeed = restTemplate.exchange(
				"/api/feed", HttpMethod.GET, new HttpEntity<>(authHeaders(follower.accessToken())), PostResponse[].class);
		assertThat(emptyFeed.getBody()).isEmpty();

		restTemplate.exchange("/api/users/" + followee.userId() + "/follow", HttpMethod.POST,
				new HttpEntity<>(authHeaders(follower.accessToken())), String.class);

		ResponseEntity<PostResponse[]> feed = restTemplate.exchange(
				"/api/feed", HttpMethod.GET, new HttpEntity<>(authHeaders(follower.accessToken())), PostResponse[].class);
		assertThat(feed.getBody()).extracting(PostResponse::id).contains(post.id());

		restTemplate.exchange("/api/posts/" + post.id() + "/like", HttpMethod.POST,
				new HttpEntity<>(authHeaders(liker.accessToken())), LikeResponse.class);

		ResponseEntity<PostResponse[]> discover = restTemplate.exchange(
				"/api/discover", HttpMethod.GET, new HttpEntity<>(authHeaders(liker.accessToken())), PostResponse[].class);
		assertThat(discover.getBody()).extracting(PostResponse::id).contains(post.id());
	}

}
