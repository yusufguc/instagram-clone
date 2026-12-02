package com.instaklon.mediaservice;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.instaklon.mediaservice.storage.MediaStorage;
import com.instaklon.mediaservice.storage.StorageUnavailableException;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;

/** The limit on concurrent uploads: one slot and a short wait, so a second upload is turned away while the first is held. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = { "instaklon.media.upload.max-concurrent=1",
		"instaklon.media.upload.wait=PT0.2S", "app.kafka.error-handler.max-attempts=3", "management.tracing.export.otlp.enabled=false",
		"management.server.port=0" })
class UploadLimitTest extends ServiceTestBase {

	private static final AtomicLong USERS = new AtomicLong(910_000);
	private static final ObjectMapper JSON = new ObjectMapper();

	@Value("${local.server.port}")
	int port;

	@Autowired
	MeterRegistry metrics;

	@MockitoSpyBean
	MediaStorage storage;

	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

	private static byte[] png() throws Exception {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB), "png", out);
		return out.toByteArray();
	}

	private HttpResponse<String> upload(String contentType, byte[] content) throws Exception {
		String boundary = "----test" + System.nanoTime();
		ByteArrayOutputStream body = new ByteArrayOutputStream();
		body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"image\"; filename=\"a.png\"\r\nContent-Type: "
				+ contentType + "\r\n\r\n").getBytes());
		body.write(content);
		body.write(("\r\n--" + boundary + "--\r\n").getBytes());
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/media"))
				.header("Content-Type", "multipart/form-data; boundary=" + boundary)
				.header("Authorization", "Bearer " + Tokens.valid(KEY, String.valueOf(USERS.incrementAndGet())))
				.POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build();
		return http.send(request, HttpResponse.BodyHandlers.ofString());
	}

	private HttpResponse<String> uploadPng() throws Exception {
		return upload("image/png", png());
	}

	private double rejected() {
		return metrics.counter("instaklon.media.upload.rejected", "reason", "busy").count();
	}

	@Test
	void aSecondUploadWhileTheFirstIsHeldIsBusyAndTheSlotComesBackWhenTheFirstEnds() throws Exception {
		CountDownLatch entered = new CountDownLatch(1), proceed = new CountDownLatch(1);
		doAnswer(invocation -> {
			entered.countDown();
			assertThat(proceed.await(30, TimeUnit.SECONDS)).isTrue();
			return invocation.callRealMethod();
		}).doCallRealMethod().when(storage).put(anyString(), any(), any());
		double before = rejected();

		CompletableFuture<HttpResponse<String>> first = CompletableFuture.supplyAsync(() -> {
			try {
				return uploadPng();
			}
			catch (Exception e) {
				throw new IllegalStateException(e);
			}
		});
		assertThat(entered.await(30, TimeUnit.SECONDS)).isTrue();

		HttpResponse<String> second = uploadPng();
		assertThat(second.statusCode()).isEqualTo(503);
		assertThat(second.headers().firstValue("Retry-After")).contains("2");
		assertThat(JSON.readTree(second.body()).get("error").asText()).isEqualTo("photo service is busy, try again");
		assertThat(rejected()).isEqualTo(before + 1);

		proceed.countDown();
		assertThat(first.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(201);
		assertThat(uploadPng().statusCode()).isEqualTo(201);
		assertThat(rejected()).isEqualTo(before + 1);
	}

	@Test
	void theSlotIsGivenBackAfterAnUploadThatFailed() throws Exception {
		// not an image: fails after the slot was taken
		assertThat(upload("image/png", "not a png".getBytes()).statusCode()).isEqualTo(400);
		assertThat(uploadPng().statusCode()).isEqualTo(201);

		// the store fails
		doThrow(new StorageUnavailableException("down", new RuntimeException())).doCallRealMethod().when(storage).put(anyString(), any(), any());
		assertThat(uploadPng().statusCode()).isEqualTo(503);
		assertThat(uploadPng().statusCode()).isEqualTo(201);

		// an Error (not a failed store) is a 500, and the slot is back too
		doThrow(new OutOfMemoryError("test")).doCallRealMethod().when(storage).put(anyString(), any(), any());
		HttpResponse<String> oom = uploadPng();
		assertThat(oom.statusCode()).isEqualTo(500);
		assertThat(uploadPng().statusCode()).isEqualTo(201);
		doCallRealMethod().when(storage).put(anyString(), any(), any());
	}

}
