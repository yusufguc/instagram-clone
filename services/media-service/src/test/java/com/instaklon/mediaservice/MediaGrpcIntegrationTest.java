package com.instaklon.mediaservice;

import com.google.protobuf.ByteString;
import com.instaklon.contracts.media.CheckOwnerReply;
import com.instaklon.contracts.media.CheckOwnerRequest;
import com.instaklon.contracts.media.DownloadReply;
import com.instaklon.contracts.media.DownloadRequest;
import com.instaklon.contracts.media.MediaGrpc;
import com.instaklon.contracts.media.SignedUrlsReply;
import com.instaklon.contracts.media.SignedUrlsRequest;
import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.NettyChannelBuilder;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The whole service over a real gRPC connection: real Postgres, a real S3 server, the generated client stub. */
class MediaGrpcIntegrationTest extends ServiceTestBase {

	private static ManagedChannel channel;
	private static MediaGrpc.MediaBlockingStub media;

	@Autowired
	JdbcTemplate jdbc;

	@BeforeAll
	static void connect() {
		channel = NettyChannelBuilder.forAddress("localhost", GRPC_PORT).usePlaintext().build();
		media = MediaGrpc.newBlockingStub(channel);
	}

	@AfterAll
	static void disconnect() {
		channel.shutdownNow();
	}

	private static String newKey() {
		return "posts/" + UUID.randomUUID() + ".jpg";
	}

	private static byte[] randomBytes(int size) {
		byte[] bytes = new byte[size];
		new Random(size).nextBytes(bytes);
		return bytes;
	}

	@Test
	void downloadReturnsTheStoredBytesAndContentType() {
		String key = newKey();
		byte[] photo = randomBytes(200_000);
		putObject(key, photo, "image/jpeg");

		DownloadReply reply = media.download(DownloadRequest.newBuilder().setKey(key).build());

		assertThat(reply.getContent().toByteArray()).isEqualTo(photo);
		assertThat(reply.getContentType()).isEqualTo("image/jpeg");
	}

	@Test
	void downloadOfAMissingObjectIsNotFoundNeverEmptyContent() {
		DownloadRequest request = DownloadRequest.newBuilder().setKey(newKey()).build();

		assertThatThrownBy(() -> media.download(request)).isInstanceOfSatisfying(StatusRuntimeException.class,
				e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.NOT_FOUND));
	}

	@Test
	void downloadWithoutAKeyIsAnInvalidArgument() {
		assertThatThrownBy(() -> media.download(DownloadRequest.getDefaultInstance())).isInstanceOfSatisfying(
				StatusRuntimeException.class, e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT));
	}

	@Test
	void everySignedUrlServesItsObject() throws Exception {
		String first = newKey();
		String second = newKey();
		byte[] firstBytes = randomBytes(1_000);
		byte[] secondBytes = randomBytes(2_000);
		putObject(first, firstBytes, "image/jpeg");
		putObject(second, secondBytes, "image/png");

		SignedUrlsReply reply = media.getSignedUrls(SignedUrlsRequest.newBuilder().addKeys(first).addKeys(second).build());

		assertThat(reply.getUrlsMap()).containsOnlyKeys(first, second);
		assertThat(fetch(reply.getUrlsOrThrow(first))).isEqualTo(firstBytes);
		assertThat(fetch(reply.getUrlsOrThrow(second))).isEqualTo(secondBytes);
	}

	@Test
	void signingDoesNotCheckThatTheObjectExists() {
		String key = newKey();

		SignedUrlsReply reply = media.getSignedUrls(SignedUrlsRequest.newBuilder().addKeys(key).build());

		assertThat(reply.getUrlsOrThrow(key)).contains(key).contains("X-Amz-Signature=");
	}

	@Test
	void noKeysGiveNoUrlsAndRepeatedKeysAreFine() {
		assertThat(media.getSignedUrls(SignedUrlsRequest.getDefaultInstance()).getUrlsMap()).isEmpty();

		String key = newKey();
		SignedUrlsReply reply = media.getSignedUrls(SignedUrlsRequest.newBuilder().addAllKeys(List.of(key, key)).build());
		assertThat(reply.getUrlsMap()).containsOnlyKeys(key);
	}

	@Test
	void theOwnerIsToldItOwnsThePhotoAndGetsTheThumbnailKey() {
		String key = newKey();
		String thumbnail = "posts/thumbnails/" + UUID.randomUUID() + ".jpg";
		insert(key, thumbnail, 41L);

		CheckOwnerReply reply = media.checkOwner(CheckOwnerRequest.newBuilder().setMediaKey(key).setUserId(41L).build());

		assertThat(reply.getOwned()).isTrue();
		assertThat(reply.getThumbnailKey()).isEqualTo(thumbnail);
	}

	@Test
	void anotherUserDoesNotOwnIt() {
		String key = newKey();
		insert(key, "posts/thumbnails/" + UUID.randomUUID() + ".jpg", 41L);

		CheckOwnerReply reply = media.checkOwner(CheckOwnerRequest.newBuilder().setMediaKey(key).setUserId(42L).build());

		assertThat(reply.getOwned()).isFalse();
		assertThat(reply.getThumbnailKey()).isEmpty();
	}

	@Test
	void aKeyWithoutARowIsNotOwned() {
		CheckOwnerReply reply = media.checkOwner(CheckOwnerRequest.newBuilder().setMediaKey(newKey()).setUserId(41L).build());

		assertThat(reply.getOwned()).isFalse();
		assertThat(reply.getThumbnailKey()).isEmpty();
	}

	@Test
	void aRowWithoutAThumbnailIsStillOwned() {
		String key = newKey();
		jdbc.update("INSERT INTO media_objects (media_key, owner_user_id) VALUES (?, ?)", key, 7L);

		CheckOwnerReply reply = media.checkOwner(CheckOwnerRequest.newBuilder().setMediaKey(key).setUserId(7L).build());

		assertThat(reply.getOwned()).isTrue();
		assertThat(reply.getThumbnailKey()).isEmpty();
	}

	@Test
	void aLargePhotoSurvivesTheRoundTrip() {
		String key = newKey();
		byte[] photo = randomBytes(3_500_000);
		putObject(key, photo, "image/jpeg");

		ByteString content = media.download(DownloadRequest.newBuilder().setKey(key).build()).getContent();

		assertThat(content.size()).isEqualTo(photo.length);
		assertThat(content.toByteArray()).isEqualTo(photo);
	}

	private void insert(String key, String thumbnailKey, long ownerUserId) {
		jdbc.update("INSERT INTO media_objects (media_key, thumbnail_key, owner_user_id) VALUES (?, ?, ?)", key, thumbnailKey,
				ownerUserId);
	}

	private static byte[] fetch(String url) throws Exception {
		HttpResponse<byte[]> response = HttpClient.newHttpClient()
				.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofByteArray());
		assertThat(response.statusCode()).isEqualTo(200);
		return response.body();
	}

}
