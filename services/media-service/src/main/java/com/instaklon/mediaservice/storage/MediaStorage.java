package com.instaklon.mediaservice.storage;

import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.GetObjectResponse;
import io.minio.GetPresignedObjectUrlArgs;
import io.minio.ListObjectsArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.Result;
import io.minio.messages.Item;
import io.minio.RemoveObjectArgs;
import io.minio.errors.ErrorResponseException;
import io.minio.http.Method;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Reads photos from Garage, signs their addresses and, since the upload moved here (ADR-0014 step 5), writes them. The
 * key may read and write the bucket but does not own it, and this service never creates the bucket.
 */
@Component
public class MediaStorage {

	private static final Logger log = LoggerFactory.getLogger(MediaStorage.class);

	// Same lifetime as the links the monolith hands out today.
	private static final int PRESIGNED_URL_EXPIRY_SECONDS = 3600;
	private static final Set<String> MISSING_OBJECT_CODES = Set.of("NoSuchKey", "NoSuchObject");

	private final MinioClient client;
	private final MinioClient presignClient;
	private final String bucket;

	public MediaStorage(@Qualifier("internalMinioClient") MinioClient client,
			@Qualifier("presignMinioClient") MinioClient presignClient, @Value("${media.bucket}") String bucket) {
		this.client = client;
		this.presignClient = presignClient;
		this.bucket = bucket;
	}

	/**
	 * @throws ObjectMissingException there is no such object
	 * @throws StorageUnavailableException storage failed in any other way
	 */
	public StoredObject download(String key) {
		try (GetObjectResponse response = client.getObject(GetObjectArgs.builder().bucket(bucket).object(key).build())) {
			byte[] content = response.readAllBytes();
			String contentType = response.headers().get("Content-Type");
			return new StoredObject(content, contentType == null ? "" : contentType);
		}
		catch (ErrorResponseException e) {
			if (MISSING_OBJECT_CODES.contains(e.errorResponse().code())) {
				throw new ObjectMissingException(key);
			}
			throw unavailable("storage refused to serve " + key + ": " + e.errorResponse().code(), e);
		}
		catch (Exception e) {
			throw unavailable("unable to download " + key, e);
		}
	}

	/**
	 * An {@link Error} in the cause chain (an OutOfMemoryError that the client wrapped in a RuntimeException) is this
	 * service failing, not the store being unavailable: it is rethrown, and ends as a 500.
	 */
	private static StorageUnavailableException unavailable(String message, Exception e) {
		for (Throwable cause = e; cause != null; cause = cause.getCause()) {
			if (cause instanceof Error error) {
				throw error;
			}
		}
		return new StorageUnavailableException(message, e);
	}

	/** @throws StorageUnavailableException the object could not be written */
	public void put(String key, byte[] content, String contentType) {
		try (InputStream stream = new ByteArrayInputStream(content)) {
			client.putObject(PutObjectArgs.builder().bucket(bucket).object(key).stream(stream, content.length, -1)
					.contentType(contentType).build());
		}
		catch (Exception e) {
			throw unavailable("unable to upload " + key, e);
		}
	}

	/** One stored object: its key and when it was written. */
	public record Listed(String key, Instant lastModified) {
	}

	/**
	 * Every stored post photo and thumbnail (prefix {@code posts/}), with its age.
	 *
	 * @throws StorageUnavailableException the bucket could not be listed
	 */
	public List<Listed> list() {
		List<Listed> objects = new ArrayList<>();
		try {
			for (Result<Item> result : client.listObjects(ListObjectsArgs.builder().bucket(bucket).prefix("posts/").recursive(true).build())) {
				Item item = result.get();
				objects.add(new Listed(item.objectName(), item.lastModified().toInstant()));
			}
		}
		catch (Exception e) {
			throw unavailable("unable to list " + bucket, e);
		}
		return objects;
	}

	/**
	 * Removes the object. One that is already gone counts as removed (S3 answers success for a missing key).
	 *
	 * @throws StorageUnavailableException the object could not be removed
	 */
	public void delete(String key) {
		try {
			client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
		}
		catch (Exception e) {
			throw unavailable("unable to delete " + key, e);
		}
	}

	/**
	 * A one-hour address the browser can load the object from. Whether the object exists is not checked.
	 *
	 * @throws StorageUnavailableException the address could not be signed
	 */
	public String presignedUrl(String key) {
		try {
			return presignClient.getPresignedObjectUrl(GetPresignedObjectUrlArgs.builder().method(Method.GET).bucket(bucket)
					.object(key).expiry(PRESIGNED_URL_EXPIRY_SECONDS, TimeUnit.SECONDS).build());
		}
		catch (Exception e) {
			throw unavailable("unable to generate presigned URL for: " + key, e);
		}
	}

	/**
	 * Signs one dummy key once the application is ready. Measured on the benchmark, the first {@code GetSignedUrls} after a
	 * start took 198 ms inside this service (the monolith's first call 278 ms, against a 300 ms deadline) and the second
	 * 7.7 ms: the signing code is cold. Presigning is a local computation (the region is fixed, so the client never
	 * connects), so this needs no storage. A failure is only logged.
	 */
	@EventListener(ApplicationReadyEvent.class)
	public void warmUpSigning() {
		try {
			presignedUrl("warmup");
			log.info("Signing path warmed up");
		}
		catch (RuntimeException e) {
			log.info("Signing path warm-up failed, ignored: {}", e.toString());
		}
	}

	/** Only says so when the bucket is missing: scripts/setup-garage.sh creates it, not this service. */
	@EventListener(ApplicationReadyEvent.class)
	void warnIfBucketIsMissing() {
		try {
			if (!client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build())) {
				log.warn("Bucket {} does not exist; downloads will fail until it is created (this service never creates it)", bucket);
			}
		}
		catch (Exception e) {
			log.warn("Could not check that bucket {} exists: {}", bucket, e.toString());
		}
	}

}
