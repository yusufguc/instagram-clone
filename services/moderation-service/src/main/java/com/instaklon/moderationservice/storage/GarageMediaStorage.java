package com.instaklon.moderationservice.storage;

import io.minio.GetObjectArgs;
import io.minio.GetPresignedObjectUrlArgs;
import io.minio.MinioClient;
import io.minio.http.HttpUtils;
import io.minio.http.Method;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * Downloads photos from the monolith's bucket with a read-only key. Temporary: when media-service owns the photos
 * (v4) this service will be handed them, not read them from storage that is not its own (ADR-0007).
 */
@Component
public class GarageMediaStorage implements MediaStorage {

	// Same lifetime as the links the monolith hands out; the admin page refetches the queue when an image stops loading.
	private static final int PRESIGNED_URL_EXPIRY_SECONDS = 3600;

	private final MinioClient client;
	// Signs for the address the browser reaches Garage at, which inside a container is not the one this service uses.
	private final MinioClient presignClient;
	private final String bucket;

	public GarageMediaStorage(@Value("${media.endpoint}") String endpoint, @Value("${media.public-endpoint}") String publicEndpoint,
			@Value("${media.bucket}") String bucket,
			@Value("${media.access-key}") String accessKey, @Value("${media.secret-key}") String secretKey) {
		// The SDK's default waits minutes for a stalled server; a listener thread must not be held that long.
		this.client = MinioClient.builder().endpoint(endpoint).credentials(accessKey, secretKey).region("garage")
				.httpClient(HttpUtils.newDefaultHttpClient(Duration.ofSeconds(5).toMillis(),
						Duration.ofSeconds(30).toMillis(), Duration.ofSeconds(30).toMillis()))
				.build();
		this.presignClient = MinioClient.builder().endpoint(publicEndpoint).credentials(accessKey, secretKey).region("garage").build();
		this.bucket = bucket;
	}

	@Override
	public String presignedUrl(String key) {
		try {
			return presignClient.getPresignedObjectUrl(GetPresignedObjectUrlArgs.builder().method(Method.GET).bucket(bucket)
					.object(key).expiry(PRESIGNED_URL_EXPIRY_SECONDS, TimeUnit.SECONDS).build());
		}
		catch (Exception e) {
			throw new IllegalStateException("unable to generate presigned URL for: " + key, e);
		}
	}

	@Override
	public byte[] download(String key) {
		try (InputStream stream = client.getObject(GetObjectArgs.builder().bucket(bucket).object(key).build())) {
			return stream.readAllBytes();
		}
		catch (Exception e) {
			throw new IllegalStateException("unable to download media: " + key, e);
		}
	}

}
