package com.instaklon.mediaservice;

import com.instaklon.mediaservice.storage.MediaStorage;
import com.instaklon.mediaservice.storage.ObjectMissingException;
import com.instaklon.mediaservice.storage.StorageUnavailableException;
import com.instaklon.mediaservice.storage.StoredObject;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The storage rules against a real S3 server. */
class MediaStorageTest extends ServiceTestBase {

	@Autowired
	MediaStorage storage;

	private static MinioClient client(String endpoint) {
		return MinioClient.builder().endpoint(endpoint).credentials("access", "secret").region("garage").build();
	}

	private static MinioClient readOnly() {
		return MinioClient.builder().endpoint(garage.s3Url()).credentials(GarageContainer.READ_KEY_ID, GarageContainer.READ_SECRET)
				.region("garage").build();
	}

	@Test
	void putStoresTheBytesWithTheirContentTypeAndDeleteRemovesThem() {
		String key = "posts/" + UUID.randomUUID() + ".png";

		storage.put(key, new byte[] { 1, 2, 3 }, "image/png");
		StoredObject object = storage.download(key);
		assertThat(object.content()).containsExactly(1, 2, 3);
		assertThat(object.contentType()).isEqualTo("image/png");

		storage.delete(key);
		assertThatThrownBy(() -> storage.download(key)).isInstanceOf(ObjectMissingException.class);
	}

	@Test
	void aWriteToAStorageThatCannotBeWrittenIsAStorageFailure() {
		MediaStorage readOnlyStorage = new MediaStorage(readOnly(), readOnly(), BUCKET);

		assertThatThrownBy(() -> readOnlyStorage.put("posts/" + UUID.randomUUID() + ".png", new byte[] { 1 }, "image/png"))
				.isInstanceOf(StorageUnavailableException.class);
	}

	@Test
	void anOutOfMemoryErrorInTheCauseChainIsNotAnUnavailableStore() throws Exception {
		MinioClient failing = mock(MinioClient.class);
		when(failing.putObject(any(PutObjectArgs.class))).thenThrow(new RuntimeException("wrapped", new OutOfMemoryError("Java heap space")));
		MediaStorage storageWithFailingClient = new MediaStorage(failing, failing, BUCKET);

		assertThatThrownBy(() -> storageWithFailingClient.put("posts/x.png", new byte[] { 1 }, "image/png"))
				.isInstanceOf(OutOfMemoryError.class);
	}

	@Test
	void downloadGivesTheBytesAndTheContentTypeTheyWereStoredWith() {
		String key = "posts/" + UUID.randomUUID() + ".png";
		putObject(key, new byte[] { 9, 8, 7 }, "image/png");

		StoredObject object = storage.download(key);

		assertThat(object.content()).containsExactly(9, 8, 7);
		assertThat(object.contentType()).isEqualTo("image/png");
	}

	@Test
	void anObjectThatIsNotThereIsMissing() {
		assertThatThrownBy(() -> storage.download("posts/" + UUID.randomUUID() + ".png")).isInstanceOf(ObjectMissingException.class);
	}

	@Test
	void aBucketThatIsNotThereIsAStorageFailureNotAMissingObject() {
		MediaStorage wrongBucket = new MediaStorage(readOnly(), readOnly(), "no-such-bucket-" + UUID.randomUUID());

		assertThatThrownBy(() -> wrongBucket.download("posts/a.png")).isInstanceOf(StorageUnavailableException.class);
	}

	@Test
	void aStorageServerThatCannotBeReachedIsAStorageFailure() {
		MediaStorage unreachable = new MediaStorage(client("http://localhost:1"), client("http://localhost:1"), BUCKET);

		assertThatThrownBy(() -> unreachable.download("posts/a.png")).isInstanceOf(StorageUnavailableException.class);
	}

	@Test
	void presignedUrlsAreSignedForThePublicEndpointNotTheInternalOne() {
		MediaStorage storage = new MediaStorage(client("http://garage:3900"), client("http://localhost:3900"), "instaklon-media");

		String url = storage.presignedUrl("posts/a.png");

		assertThat(url).startsWith("http://localhost:3900/instaklon-media/posts/a.png?");
		assertThat(url).contains("X-Amz-Signature=").contains("X-Amz-Expires=3600").doesNotContain("garage:3900");
	}

	@Test
	void theSigningWarmUpRunsWithoutError() {
		storage.warmUpSigning();
	}

	@Test
	void aFailingSigningWarmUpIsIgnored() {
		// No fixed region and an address nobody listens on: signing has to ask the server, which fails.
		MinioClient unreachable = MinioClient.builder().endpoint("http://127.0.0.1:1").credentials("access", "secret").build();

		new MediaStorage(readOnly(), unreachable, BUCKET).warmUpSigning();
	}

}
