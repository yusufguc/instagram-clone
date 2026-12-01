package com.instaklon.mediaservice;

import com.instaklon.mediaservice.storage.MediaStorage;
import com.instaklon.mediaservice.storage.ObjectMissingException;
import com.instaklon.mediaservice.storage.StorageUnavailableException;
import com.instaklon.mediaservice.storage.StoredObject;
import io.minio.MinioClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
	void theReadOnlyKeyCannotWrite() {
		assertThatThrownBy(() -> readOnly().putObject(io.minio.PutObjectArgs.builder().bucket(BUCKET)
				.object("posts/" + UUID.randomUUID() + ".png").stream(new java.io.ByteArrayInputStream(new byte[] { 1 }), 1, -1)
				.build())).isInstanceOfSatisfying(io.minio.errors.ErrorResponseException.class,
						e -> assertThat(e.errorResponse().code()).isEqualTo("AccessDenied"));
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
