package com.instaklon.mediaservice;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.instaklon.events.Topics;
import com.instaklon.events.post.PostUploadedEvent;
import com.instaklon.mediaservice.storage.MediaStorage;
import com.instaklon.mediaservice.storage.StoredObject;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The browser's upload (ADR-0014 step 5), over a real HTTP port because the size limits belong to the servlet container
 * and MockMvc does not apply them: real Postgres, Kafka, Garage, and a stub of identity-service's key set.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = { "app.kafka.error-handler.max-attempts=3",
		"app.kafka.error-handler.initial-interval=PT0.1S", "app.kafka.error-handler.max-interval=PT0.5S",
		"management.tracing.export.otlp.enabled=false", "management.server.port=0" })
class UploadApiTest extends ServiceTestBase {

	private static final AtomicLong USERS = new AtomicLong(900_000);
	private static final ObjectMapper JSON = new ObjectMapper();

	@Value("${local.server.port}")
	int port;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	MediaStorage storage;

	@Autowired
	OwnershipRepository ownership;

	@Autowired
	KafkaTemplate<String, Object> kafkaTemplate;

	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

	private static byte[] png(int width, int height) throws IOException {
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = image.createGraphics();
		g.setColor(Color.ORANGE);
		g.fillRect(0, 0, width, height);
		g.dispose();
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(image, "png", out);
		return out.toByteArray();
	}

	private HttpResponse<String> upload(String token, String partName, String fileName, String contentType, byte[] content)
			throws Exception {
		String boundary = "----test" + System.nanoTime();
		ByteArrayOutputStream body = new ByteArrayOutputStream();
		body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + partName + "\"; filename=\"" + fileName
				+ "\"\r\nContent-Type: " + contentType + "\r\n\r\n").getBytes());
		body.write(content);
		body.write(("\r\n--" + boundary + "--\r\n").getBytes());
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/media"))
				.header("Content-Type", "multipart/form-data; boundary=" + boundary)
				.POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()));
		if (token != null) {
			request.header("Authorization", "Bearer " + token);
		}
		return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
	}

	private static String tokenOf(long user) {
		return Tokens.valid(KEY, String.valueOf(user));
	}

	private Map<String, Object> row(String mediaKey) {
		return jdbc.queryForMap("SELECT media_key, thumbnail_key, owner_user_id, post_id FROM media_objects WHERE media_key = ?", mediaKey);
	}

	@Test
	void anImageIsStoredWithItsThumbnailAndTheTokensUserIsRecordedAsOwner() throws Exception {
		long user = USERS.incrementAndGet();

		HttpResponse<String> response = upload(tokenOf(user), "image", "holiday.png", "image/png", png(900, 600));

		assertThat(response.statusCode()).isEqualTo(201);
		JsonNode json = JSON.readTree(response.body());
		String mediaKey = json.get("mediaKey").asText(), thumbnailKey = json.get("thumbnailKey").asText();
		assertThat(mediaKey).matches("posts/[0-9a-f-]{36}\\.png");
		assertThat(thumbnailKey).matches("posts/thumbnails/[0-9a-f-]{36}\\.jpg");

		StoredObject original = storage.download(mediaKey);
		assertThat(original.contentType()).isEqualTo("image/png");
		assertThat(ImageIO.read(new ByteArrayInputStream(original.content())).getWidth()).isEqualTo(900);
		StoredObject thumbnail = storage.download(thumbnailKey);
		assertThat(thumbnail.contentType()).isEqualTo("image/jpeg");
		BufferedImage thumbnailImage = ImageIO.read(new ByteArrayInputStream(thumbnail.content()));
		assertThat(thumbnailImage.getWidth()).isEqualTo(300);
		assertThat(thumbnailImage.getHeight()).isEqualTo(200);

		Map<String, Object> row = row(mediaKey);
		assertThat(row.get("owner_user_id")).isEqualTo(user);
		assertThat(row.get("thumbnail_key")).isEqualTo(thumbnailKey);
		assertThat(row.get("post_id")).isNull();
	}

	@Test
	void aTallImageIsDecodedSubsampledAndStillGetsAThreeHundredPixelWideThumbnail() throws Exception {
		long user = USERS.incrementAndGet();

		HttpResponse<String> response = upload(tokenOf(user), "image", "strip.png", "image/png", png(600, 12_000));

		assertThat(response.statusCode()).isEqualTo(201);
		String thumbnailKey = JSON.readTree(response.body()).get("thumbnailKey").asText();
		BufferedImage thumbnail = ImageIO.read(new ByteArrayInputStream(storage.download(thumbnailKey).content()));
		assertThat(thumbnail.getWidth()).isEqualTo(300);
	}

	@Test
	void aSmallImageKeepsItsWidthAndABigOneIsStillAThreeHundredPixelThumbnail() throws Exception {
		long user = USERS.incrementAndGet();

		JsonNode small = JSON.readTree(upload(tokenOf(user), "image", "a.png", "image/png", png(120, 80)).body());
		JsonNode big = JSON.readTree(upload(tokenOf(user), "image", "b.png", "image/png", png(6000, 4000)).body());

		assertThat(ImageIO.read(new ByteArrayInputStream(storage.download(small.get("thumbnailKey").asText()).content())).getWidth())
				.isEqualTo(120);
		BufferedImage bigThumbnail = ImageIO.read(new ByteArrayInputStream(storage.download(big.get("thumbnailKey").asText()).content()));
		assertThat(bigThumbnail.getWidth()).isEqualTo(300);
		assertThat(bigThumbnail.getHeight()).isEqualTo(200);
	}

	@Test
	void aFileNameWithoutASafeExtensionGivesAKeyWithoutOne() throws Exception {
		long user = USERS.incrementAndGet();

		JsonNode json = JSON.readTree(upload(tokenOf(user), "image", "evil.p/../ng", "image/png", png(10, 10)).body());

		assertThat(json.get("mediaKey").asText()).matches("posts/[0-9a-f-]{36}");
	}

	@Test
	void somethingThatIsNotAnImageIsRejectedAndNothingIsStored() throws Exception {
		long user = USERS.incrementAndGet();
		long before = jdbc.queryForObject("SELECT count(*) FROM media_objects WHERE owner_user_id = ?", Long.class, user);

		HttpResponse<String> text = upload(tokenOf(user), "image", "notes.txt", "text/plain", "hello".getBytes());
		assertThat(text.statusCode()).isEqualTo(400);
		assertThat(JSON.readTree(text.body()).get("error").asText()).isEqualTo("file must be an image");

		// says image/png but is not one
		HttpResponse<String> fake = upload(tokenOf(user), "image", "fake.png", "image/png", "not a png at all".getBytes());
		assertThat(fake.statusCode()).isEqualTo(400);
		assertThat(JSON.readTree(fake.body()).get("error").asText()).isEqualTo("unsupported image format");

		HttpResponse<String> empty = upload(tokenOf(user), "image", "empty.png", "image/png", new byte[0]);
		assertThat(empty.statusCode()).isEqualTo(400);

		assertThat(jdbc.queryForObject("SELECT count(*) FROM media_objects WHERE owner_user_id = ?", Long.class, user)).isEqualTo(before);
	}

	@Test
	void aRequestWithoutTheImagePartIsBad() throws Exception {
		HttpResponse<String> response = upload(tokenOf(USERS.incrementAndGet()), "photo", "a.png", "image/png", png(10, 10));

		assertThat(response.statusCode()).isEqualTo(400);
	}

	@Test
	void aFileOverTenMegabytesIsRefusedWith413() throws Exception {
		byte[] content = new byte[10 * 1024 * 1024 + 1024];
		new Random(1).nextBytes(content);

		HttpResponse<String> response = upload(tokenOf(USERS.incrementAndGet()), "image", "big.png", "image/png", content);

		assertThat(response.statusCode()).isEqualTo(413);
		assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("application/json");
		assertThat(JSON.readTree(response.body()).get("error").asText()).isEqualTo("file too large, the limit is 10 MB");
	}

	@Test
	void noTokenOrABadOneIsAnEmptyUnauthorized() throws Exception {
		HttpResponse<String> none = upload(null, "image", "a.png", "image/png", png(10, 10));
		HttpResponse<String> expired = upload(Tokens.expired(KEY, "5"), "image", "a.png", "image/png", png(10, 10));
		HttpResponse<String> foreign = upload(Tokens.valid(Tokens.newKey(), "5"), "image", "a.png", "image/png", png(10, 10));

		assertThat(none.statusCode()).isEqualTo(401);
		assertThat(none.body()).isEmpty();
		assertThat(expired.statusCode()).isEqualTo(401);
		assertThat(foreign.statusCode()).isEqualTo(401);
	}

	@Test
	void thePostUploadedEventThatFollowsFillsThePostAndKeepsTheOwner() throws Exception {
		long user = USERS.incrementAndGet(), post = USERS.incrementAndGet();
		JsonNode json = JSON.readTree(upload(tokenOf(user), "image", "a.png", "image/png", png(50, 50)).body());
		String mediaKey = json.get("mediaKey").asText(), thumbnailKey = json.get("thumbnailKey").asText();

		kafkaTemplate.send(Topics.POST_UPLOADED, String.valueOf(post),
				new PostUploadedEvent(post, user, mediaKey, "ayse", "c", System.currentTimeMillis(), thumbnailKey)).get();

		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(row(mediaKey).get("post_id")).isEqualTo(post));
		assertThat(row(mediaKey).get("owner_user_id")).isEqualTo(user);
		assertThat(row(mediaKey).get("thumbnail_key")).isEqualTo(thumbnailKey);
		// an event that names someone else as the author cannot take the photo over
		kafkaTemplate.send(Topics.POST_UPLOADED, String.valueOf(post),
				new PostUploadedEvent(post, user + 1, mediaKey, "bob", "c", System.currentTimeMillis(), thumbnailKey)).get();
		kafkaTemplate.send(Topics.POST_UPLOADED, "marker", new PostUploadedEvent(post + 1, user, "posts/marker-" + post + ".png", "u",
				"c", 1L, null)).get();
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
				assertThat(jdbc.queryForObject("SELECT count(*) FROM media_objects WHERE media_key = ?", Long.class, "posts/marker-" + post + ".png"))
						.isEqualTo(1L));
		assertThat(row(mediaKey).get("owner_user_id")).isEqualTo(user);
	}

	@Test
	void theUploadedPhotoIsOwnedByItsUploaderForCheckOwnerBeforeAnyPostExists() throws Exception {
		long user = USERS.incrementAndGet();
		JsonNode json = JSON.readTree(upload(tokenOf(user), "image", "a.png", "image/png", png(50, 50)).body());

		assertThat(ownership.thumbnailKeyIfOwnedBy(json.get("mediaKey").asText(), user)).contains(json.get("thumbnailKey").asText());
		assertThat(ownership.thumbnailKeyIfOwnedBy(json.get("mediaKey").asText(), user + 1)).isEmpty();
	}

	@Test
	void theApiDocumentIsPublicAndListsTheUploadWithItsAlwaysPresentFieldsRequired() throws Exception {
		HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v3/api-docs")).build(),
				HttpResponse.BodyHandlers.ofString());

		assertThat(response.statusCode()).isEqualTo(200);
		JsonNode document = JSON.readTree(response.body());
		assertThat(document.at("/paths/~1api~1media/post/operationId").asText()).isEqualTo("uploadMedia");
		assertThat(document.at("/paths/~1api~1media/post/responses/201").isMissingNode()).isFalse();
		assertThat(document.at("/paths/~1api~1media/post/responses/503").isMissingNode()).isFalse();
		assertThat(document.at("/components/schemas/UploadResponse/required")).extracting(JsonNode::asText)
				.containsExactlyInAnyOrder("mediaKey", "thumbnailKey");
	}

	@Test
	void actuatorIsNotServedOnThePublicPort() throws Exception {
		HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/prometheus")).build(),
				HttpResponse.BodyHandlers.ofString());

		assertThat(response.statusCode()).isIn(401, 404);
		assertThat(response.body()).doesNotContain("jvm_memory");
	}

}
