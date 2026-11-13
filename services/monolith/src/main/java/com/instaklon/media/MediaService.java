package com.instaklon.media;

import com.instaklon.common.BadRequestException;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.GetPresignedObjectUrlArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.http.Method;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Service
public class MediaService {

	private static final int THUMBNAIL_WIDTH = 300;
	private static final int PRESIGNED_URL_EXPIRY_SECONDS = 3600;

	private final MinioClient minioClient;
	private final MinioClient presignClient;
	private final String bucket;

	public MediaService(MinioClient minioClient, @Qualifier("presignMinioClient") MinioClient presignClient,
			@Value("${media.bucket}") String bucket) {
		this.minioClient = minioClient;
		this.presignClient = presignClient;
		this.bucket = bucket;
	}

	@PostConstruct
	void ensureBucketExists() {
		try {
			boolean exists = minioClient.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
			if (!exists) {
				minioClient.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
			}
		}
		catch (Exception e) {
			throw new IllegalStateException("unable to verify/create media bucket: " + bucket, e);
		}
	}

	public UploadedMedia upload(MultipartFile file) {
		validate(file);

		byte[] original = readBytes(file);
		byte[] thumbnail = generateThumbnail(original);

		String extension = extensionOf(file.getOriginalFilename());
		String mediaKey = "posts/" + UUID.randomUUID() + extension;
		String thumbnailKey = "posts/thumbnails/" + UUID.randomUUID() + ".jpg";

		putObject(mediaKey, original, file.getContentType());
		try {
			putObject(thumbnailKey, thumbnail, "image/jpeg");
		}
		catch (RuntimeException e) {
			try {
				delete(mediaKey);
			}
			catch (RuntimeException ignored) {
				// left for the periodic cleanup
			}
			throw e;
		}

		return new UploadedMedia(mediaKey, thumbnailKey);
	}

	/** One stored file: its key and when it was written. */
	public record StoredObject(String key, java.time.Instant lastModified) {
	}

	/** Every stored post image and thumbnail, with its age. */
	public java.util.List<StoredObject> list() {
		java.util.List<StoredObject> objects = new java.util.ArrayList<>();
		try {
			for (io.minio.Result<io.minio.messages.Item> result : minioClient.listObjects(io.minio.ListObjectsArgs.builder()
					.bucket(bucket).prefix("posts/").recursive(true).build())) {
				io.minio.messages.Item item = result.get();
				objects.add(new StoredObject(item.objectName(), item.lastModified().toInstant()));
			}
		}
		catch (Exception e) {
			throw new IllegalStateException("unable to list media in " + bucket, e);
		}
		return objects;
	}

	public void delete(String key) {
		try {
			minioClient.removeObject(io.minio.RemoveObjectArgs.builder().bucket(bucket).object(key).build());
		}
		catch (Exception e) {
			throw new IllegalStateException("unable to delete media: " + key, e);
		}
	}

	public String presignedUrl(String key) {
		try {
			return presignClient.getPresignedObjectUrl(GetPresignedObjectUrlArgs.builder()
					.method(Method.GET)
					.bucket(bucket)
					.object(key)
					.expiry(PRESIGNED_URL_EXPIRY_SECONDS, TimeUnit.SECONDS)
					.build());
		}
		catch (Exception e) {
			throw new IllegalStateException("unable to generate presigned URL for: " + key, e);
		}
	}

	public byte[] download(String key) {
		try (InputStream stream = minioClient.getObject(GetObjectArgs.builder().bucket(bucket).object(key).build())) {
			return stream.readAllBytes();
		}
		catch (Exception e) {
			throw new IllegalStateException("unable to download media: " + key, e);
		}
	}

	private void validate(MultipartFile file) {
		if (file.isEmpty()) {
			throw new BadRequestException("image file is required");
		}
		String contentType = file.getContentType();
		if (contentType == null || !contentType.startsWith("image/")) {
			throw new BadRequestException("file must be an image");
		}
	}

	private byte[] readBytes(MultipartFile file) {
		try {
			return file.getBytes();
		}
		catch (IOException e) {
			throw new BadRequestException("unable to read uploaded file");
		}
	}

	private byte[] generateThumbnail(byte[] original) {
		try {
			BufferedImage source = ImageIO.read(new ByteArrayInputStream(original));
			if (source == null) {
				throw new BadRequestException("unsupported image format");
			}

			int targetWidth = Math.min(THUMBNAIL_WIDTH, source.getWidth());
			int targetHeight = Math.max(1, source.getHeight() * targetWidth / source.getWidth());

			BufferedImage thumbnail = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_RGB);
			Graphics2D g = thumbnail.createGraphics();
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g.drawImage(source, 0, 0, targetWidth, targetHeight, null);
			g.dispose();

			ByteArrayOutputStream out = new ByteArrayOutputStream();
			ImageIO.write(thumbnail, "jpg", out);
			return out.toByteArray();
		}
		catch (IOException e) {
			throw new IllegalStateException("unable to generate thumbnail", e);
		}
	}

	private void putObject(String key, byte[] content, String contentType) {
		try (InputStream stream = new ByteArrayInputStream(content)) {
			minioClient.putObject(PutObjectArgs.builder()
					.bucket(bucket)
					.object(key)
					.stream(stream, content.length, -1)
					.contentType(contentType)
					.build());
		}
		catch (Exception e) {
			throw new IllegalStateException("unable to upload media: " + key, e);
		}
	}

	private String extensionOf(String originalFilename) {
		if (originalFilename == null) {
			return "";
		}
		int dotIndex = originalFilename.lastIndexOf('.');
		return dotIndex >= 0 ? originalFilename.substring(dotIndex) : "";
	}

}
