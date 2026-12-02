package com.instaklon.mediaservice.api;

import com.instaklon.mediaservice.OwnershipRepository;
import com.instaklon.mediaservice.storage.MediaStorage;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The upload (ADR-0014 step 5), ported from the monolith's {@code MediaService.upload}: the same validation, the same
 * keys, the same 300 px JPEG thumbnail. Both objects are written, then the owner is recorded with no post yet; the
 * {@code post-uploaded} event fills {@code post_id} later.
 */
@Service
public class UploadService {

	private static final Logger log = LoggerFactory.getLogger(UploadService.class);

	private static final int THUMBNAIL_WIDTH = 300;
	// The decoder skips whole pixels so that the longer side comes out at about this many (never the width alone: a 1200 x 50,000
	// JPEG is under 1 MB on the wire and 240 MB decoded, in a service that runs with a heap of 128 MiB).
	private static final int DECODE_LONG_SIDE = 1200;
	// A header that promises more pixels than this is refused before decoding. 48-megapixel phone photos are well under it.
	private static final long MAX_PIXELS = 50_000_000L;
	// What one decode may hold at most, whatever the shape; about 16 MiB as RGB.
	private static final long MAX_DECODED_PIXELS = 4_000_000L;
	private static final Pattern SAFE_EXTENSION = Pattern.compile("\\.[A-Za-z0-9]{1,8}");

	private final MediaStorage storage;
	private final OwnershipRepository ownership;
	private final MeterRegistry metrics;
	private final UploadLimiter limiter;

	public UploadService(MediaStorage storage, OwnershipRepository ownership, MeterRegistry metrics, UploadLimiter limiter) {
		this.storage = storage;
		this.ownership = ownership;
		this.metrics = metrics;
		this.limiter = limiter;
	}

	/**
	 * @throws UploadBusyException no upload slot became free in time
	 * @throws InvalidUploadException the file is empty, not an image or not a readable one
	 * @throws com.instaklon.mediaservice.storage.StorageUnavailableException a write failed
	 * @throws DataAccessException the owner could not be recorded
	 */
	public UploadResponse upload(MultipartFile file, long ownerUserId) {
		validate(file);
		// Before the first byte is held in the heap, and given back whatever happens.
		if (!limiter.tryAcquire()) {
			metrics.counter("instaklon.media.upload.rejected", "reason", "busy").increment();
			log.warn("Upload rejected: all upload slots are taken");
			throw new UploadBusyException();
		}
		try {
			return store(file, ownerUserId);
		}
		finally {
			limiter.release();
		}
	}

	private UploadResponse store(MultipartFile file, long ownerUserId) {
		byte[] original = readBytes(file);
		byte[] thumbnail = generateThumbnail(original);

		String mediaKey = "posts/" + UUID.randomUUID() + extensionOf(file.getOriginalFilename());
		String thumbnailKey = "posts/thumbnails/" + UUID.randomUUID() + ".jpg";

		storage.put(mediaKey, original, file.getContentType());
		try {
			storage.put(thumbnailKey, thumbnail, "image/jpeg");
		}
		catch (RuntimeException e) {
			removeQuietly(mediaKey);
			throw e;
		}
		try {
			ownership.record(mediaKey, thumbnailKey, ownerUserId, null, null);
		}
		catch (RuntimeException e) {
			// Nobody can post objects that have no row, so they would only be orphans.
			removeQuietly(mediaKey);
			removeQuietly(thumbnailKey);
			throw e;
		}
		metrics.counter("instaklon.media.uploaded").increment();
		return new UploadResponse(mediaKey, thumbnailKey);
	}

	private void removeQuietly(String key) {
		try {
			storage.delete(key);
		}
		catch (RuntimeException ignored) {
			log.warn("Could not remove {} after a failed upload, left for the cleanup", key);
		}
	}

	private static void validate(MultipartFile file) {
		if (file.isEmpty()) {
			throw new InvalidUploadException("image file is required");
		}
		String contentType = file.getContentType();
		if (contentType == null || !contentType.startsWith("image/")) {
			throw new InvalidUploadException("file must be an image");
		}
	}

	private static byte[] readBytes(MultipartFile file) {
		try {
			return file.getBytes();
		}
		catch (IOException e) {
			throw new InvalidUploadException("unable to read uploaded file");
		}
	}

	private static byte[] generateThumbnail(byte[] original) {
		try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(original))) {
			Iterator<ImageReader> readers = input == null ? null : ImageIO.getImageReaders(input);
			if (readers == null || !readers.hasNext()) {
				throw new InvalidUploadException("unsupported image format");
			}
			ImageReader reader = readers.next();
			try {
				reader.setInput(input, true, true);
				int width = reader.getWidth(0);
				int height = reader.getHeight(0);
				if (width <= 0 || height <= 0) {
					throw new InvalidUploadException("unsupported image format");
				}
				ImageReadParam param = reader.getDefaultReadParam();
				int step = decodeStep(width, height);
				param.setSourceSubsampling(step, step, 0, 0);
				BufferedImage source = reader.read(0, param);
				return scaleToJpeg(source);
			}
			finally {
				reader.dispose();
			}
		}
		catch (IOException | RuntimeException e) {
			if (e instanceof InvalidUploadException invalid) {
				throw invalid;
			}
			// A file that has an image's header and a broken body: the monolith answered 500, but it is the file's fault.
			throw new InvalidUploadException("unsupported image format");
		}
	}

	/**
	 * How many pixels the decoder skips in both directions. Aims at {@value #DECODE_LONG_SIDE} px on the longer side, but never
	 * below the thumbnail's width when the image has that many (a 600 x 12,000 strip still gets a 300 px wide thumbnail), and
	 * raised further when that would still decode more than {@value #MAX_DECODED_PIXELS} pixels.
	 *
	 * @throws InvalidUploadException the header says the image has more than {@value #MAX_PIXELS} pixels
	 */
	static int decodeStep(int width, int height) {
		if ((long) width * height > MAX_PIXELS) {
			throw new InvalidUploadException("image is too large");
		}
		long longSide = Math.max(width, height);
		long step = Math.min((longSide + DECODE_LONG_SIDE - 1) / DECODE_LONG_SIDE, Math.max(1, width / THUMBNAIL_WIDTH));
		step = Math.max(1, step);
		while (((width + step - 1) / step) * ((height + step - 1) / step) > MAX_DECODED_PIXELS) {
			step++;
		}
		return (int) step;
	}

	private static byte[] scaleToJpeg(BufferedImage source) throws IOException {
		int targetWidth = Math.min(THUMBNAIL_WIDTH, source.getWidth());
		int targetHeight = (int) Math.max(1, (long) source.getHeight() * targetWidth / source.getWidth());

		BufferedImage thumbnail = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = thumbnail.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.drawImage(source, 0, 0, targetWidth, targetHeight, null);
		g.dispose();

		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(thumbnail, "jpg", out);
		return out.toByteArray();
	}

	/** The part of the file name after its last dot, when it is a plain one; the name is the user's, the key is ours. */
	private static String extensionOf(String originalFilename) {
		if (originalFilename == null) {
			return "";
		}
		int dotIndex = originalFilename.lastIndexOf('.');
		String extension = dotIndex >= 0 ? originalFilename.substring(dotIndex) : "";
		return SAFE_EXTENSION.matcher(extension).matches() ? extension : "";
	}

}
