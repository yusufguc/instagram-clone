package com.instaklon;

import com.instaklon.events.Topics;
import com.instaklon.events.moderation.ModerationVerdict;
import com.instaklon.events.moderation.PostModeratedEvent;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.user.Role;
import com.instaklon.user.UserRepository;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The monolith's half of post moderation (ADR-0007). It no longer looks at images: an uploaded post stays PENDING
 * until moderation-service's verdict arrives as a {@code post-moderated} message, and this test plays that service
 * by publishing the messages itself. (The full path through both services is exercised by hand and by the
 * moderation-service tests; each service is tested against the contract between them.)
 *
 * Object storage is NOT Testcontainers-managed here; the upload tests rely on the local dev Garage container
 * (./scripts/setup.sh) being up, since Spring Boot has no built-in @ServiceConnection for a generic S3-compatible store.
 */
class PostModerationIntegrationTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	PostRepository postRepository;

	@Autowired
	KafkaTemplate<String, Object> kafkaTemplate;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	UserRepository userRepository;

	private AuthResponse registerUser(String username) {
		return restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest(username, username + "@example.com", "password123"), AuthResponse.class).getBody();
	}

	private Post pendingPost(AuthResponse author, String caption) {
		return postRepository.save(Post.builder().userId(author.userId()).caption(caption).status(PostStatus.PENDING)
				.mediaKey("m/" + caption).thumbnailKey("t/" + caption).build());
	}

	private void verdict(Post post, ModerationVerdict verdict) throws Exception {
		kafkaTemplate.send(Topics.POST_MODERATED, post.getId().toString(), new PostModeratedEvent(post.getId(), verdict, 0.5)).get();
	}

	private PostStatus statusOf(Post post) {
		return postRepository.findById(post.getId()).orElseThrow().getStatus();
	}

	/** Messages on a topic partition are handled in order: once the marker post is decided, everything sent before it was handled. */
	private void awaitHandled(AuthResponse author, String name) throws Exception {
		Post marker = pendingPost(author, name);
		verdict(marker, ModerationVerdict.SAFE);
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(statusOf(marker)).isEqualTo(PostStatus.PUBLISHED));
	}

	private int rejectionNotificationsQueuedFor(Post post) {
		return jdbc.queryForObject("select count(*) from outbox_events where topic = 'notifications' and payload_type = 'notification'"
				+ " and payload like '%\"type\":\"POST_REJECTED\"%' and payload like ?", Integer.class,
				"%\"postId\":" + post.getId() + ",%");
	}

	@Test
	void anUploadedPostStaysPendingUntilAVerdictArrives() throws Exception {
		AuthResponse author = registerUser("mod_upload");

		ResponseEntity<PostResponse> response = upload(author.accessToken(), tinyPngBytes(), PostResponse.class);

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		assertThat(response.getBody().status()).isEqualTo(PostStatus.PENDING);
		assertThat(response.getBody().imageUrl()).isNotBlank();
		assertThat(response.getBody().thumbnailUrl()).isNotBlank();
		// the presigned URL must actually serve the uploaded bytes back
		HttpResponse<byte[]> imageResponse = HttpClient.newHttpClient().send(
				HttpRequest.newBuilder(URI.create(response.getBody().imageUrl())).GET().build(),
				HttpResponse.BodyHandlers.ofByteArray());
		assertThat(imageResponse.statusCode()).isEqualTo(200);
		// nothing in this application decides on its own
		Thread.sleep(2000);
		assertThat(postRepository.findById(response.getBody().id()).orElseThrow().getStatus()).isEqualTo(PostStatus.PENDING);
	}

	@Test
	void aSafeVerdictPublishesThePostWithoutNotifyingAnyone() throws Exception {
		AuthResponse author = registerUser("mod_safe");
		Post post = pendingPost(author, "safe");

		verdict(post, ModerationVerdict.SAFE);

		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(statusOf(post)).isEqualTo(PostStatus.PUBLISHED));
		assertThat(rejectionNotificationsQueuedFor(post)).isZero();
	}

	@Test
	void aFlaggedVerdictSendsThePostToTheAdminQueue() throws Exception {
		AuthResponse author = registerUser("mod_flagged");
		Post post = pendingPost(author, "flagged by model");
		var registered = registerUser("mod_flagged_admin");
		var user = userRepository.findById(registered.userId()).orElseThrow();
		user.setRole(Role.ADMIN);
		userRepository.save(user);
		// The role is a claim of the access token: use one issued after the promotion.
		var admin = restTemplate.postForEntity("/api/auth/login",
				new com.instaklon.user.dto.LoginRequest("mod_flagged_admin@example.com", "password123"), AuthResponse.class).getBody();

		verdict(post, ModerationVerdict.FLAGGED);

		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(statusOf(post)).isEqualTo(PostStatus.FLAGGED));
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(admin.accessToken());
		PostResponse[] queue = restTemplate.exchange("/api/admin/moderation/flagged?limit=100", HttpMethod.GET,
				new HttpEntity<>(headers), PostResponse[].class).getBody();
		assertThat(java.util.Arrays.stream(queue).map(PostResponse::id)).contains(post.getId());
		assertThat(rejectionNotificationsQueuedFor(post)).isZero();
	}

	@Test
	void aRejectedVerdictRejectsThePostAndNotifiesTheAuthorExactlyOnceEvenWhenDeliveredTwice() throws Exception {
		AuthResponse author = registerUser("mod_rejected");
		Post post = pendingPost(author, "rejected");

		verdict(post, ModerationVerdict.REJECTED);
		verdict(post, ModerationVerdict.REJECTED);
		awaitHandled(author, "marker for rejected");

		assertThat(statusOf(post)).isEqualTo(PostStatus.REJECTED);
		assertThat(rejectionNotificationsQueuedFor(post)).isEqualTo(1);
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(jdbc.queryForObject(
				"select count(*) from notifications where type = 'POST_REJECTED' and post_id = ? and recipient_user_id = ?",
				Integer.class, post.getId(), author.userId())).isEqualTo(1));
	}

	@Test
	void aPostThatIsNoLongerPendingIsNotOverwrittenByALateVerdict() throws Exception {
		AuthResponse author = registerUser("mod_late");
		Post approvedByAnAdmin = pendingPost(author, "approved meanwhile");
		Post rejectedByAnAdmin = pendingPost(author, "rejected meanwhile");
		// what an admin's decision leaves behind: the post is no longer PENDING when the model's answer arrives
		approvedByAnAdmin.setStatus(PostStatus.PUBLISHED);
		rejectedByAnAdmin.setStatus(PostStatus.REJECTED);
		postRepository.save(approvedByAnAdmin);
		postRepository.save(rejectedByAnAdmin);

		verdict(approvedByAnAdmin, ModerationVerdict.REJECTED);
		verdict(rejectedByAnAdmin, ModerationVerdict.SAFE);
		awaitHandled(author, "marker for late");

		assertThat(statusOf(approvedByAnAdmin)).isEqualTo(PostStatus.PUBLISHED);
		assertThat(statusOf(rejectedByAnAdmin)).isEqualTo(PostStatus.REJECTED);
		assertThat(rejectionNotificationsQueuedFor(approvedByAnAdmin)).isZero();
	}

	@Test
	void aVerdictForAPostThisDatabaseDoesNotKnowIsIgnoredAndTheNextOneIsHandled() throws Exception {
		AuthResponse author = registerUser("mod_unknown");
		kafkaTemplate.send(Topics.POST_MODERATED, "999999999",
				new PostModeratedEvent(999_999_999L, ModerationVerdict.REJECTED, 0.9)).get();

		awaitHandled(author, "marker for unknown");
	}

	@Test
	void photoLargerThanTheSpringDefaultIsAccepted() throws IOException {
		byte[] photo = noisePngBytes(800);
		assertThat(photo.length).isGreaterThan(1024 * 1024);

		ResponseEntity<PostResponse> response = upload(register("bigphoto"), photo, PostResponse.class);

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
	}

	@Test
	void uploadOverTheLimitIsRejectedWith413() {
		byte[] tooBig = new byte[11 * 1024 * 1024];

		ResponseEntity<String> response = upload(register("hugefile"), tooBig, String.class);

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
	}

	private String register(String username) {
		return registerUser(username).accessToken();
	}

	private <T> ResponseEntity<T> upload(String accessToken, byte[] image, Class<T> type) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(accessToken);
		headers.setContentType(MediaType.MULTIPART_FORM_DATA);
		MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
		body.add("caption", "size test");
		body.add("image", new ByteArrayResource(image) {
			@Override
			public String getFilename() {
				return "photo.png";
			}
		});
		return restTemplate.exchange("/api/posts", HttpMethod.POST, new HttpEntity<>(body, headers), type);
	}

	// Random pixels do not compress, so this stands in for a real photo's size.
	private byte[] noisePngBytes(int side) throws IOException {
		java.util.Random random = new java.util.Random(7);
		BufferedImage image = new BufferedImage(side, side, BufferedImage.TYPE_INT_RGB);
		for (int x = 0; x < side; x++) {
			for (int y = 0; y < side; y++) {
				image.setRGB(x, y, random.nextInt(0x1000000));
			}
		}
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		javax.imageio.ImageIO.write(image, "png", out);
		return out.toByteArray();
	}

	private byte[] tinyPngBytes() throws IOException {
		BufferedImage image = new BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(image, "png", out);
		return out.toByteArray();
	}

}
