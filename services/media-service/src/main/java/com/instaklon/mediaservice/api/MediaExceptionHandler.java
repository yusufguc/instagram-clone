package com.instaklon.mediaservice.api;

import com.instaklon.mediaservice.storage.StorageUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

/**
 * Same body shape as core-service's handler ({@code {"error": ...}}), which the frontend already understands. A failed
 * dependency is a 503 with a generic message, never its internals.
 */
@RestControllerAdvice
class MediaExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(MediaExceptionHandler.class);

	@ExceptionHandler(InvalidUploadException.class)
	ResponseEntity<Map<String, String>> invalid(InvalidUploadException e) {
		return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
	}

	// The servlet container's multipart limit (spring.servlet.multipart) refuses before any of our code runs; without this
	// the 413 has no body at all.
	@ExceptionHandler(MaxUploadSizeExceededException.class)
	ResponseEntity<Map<String, String>> tooLarge(MaxUploadSizeExceededException e) {
		return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).body(Map.of("error", "file too large, the limit is 10 MB"));
	}

	@ExceptionHandler(UploadBusyException.class)
	ResponseEntity<Map<String, String>> busy(UploadBusyException e) {
		return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header(HttpHeaders.RETRY_AFTER, "2")
				.body(Map.of("error", e.getMessage()));
	}

	@ExceptionHandler({ StorageUnavailableException.class, DataAccessException.class })
	ResponseEntity<Map<String, String>> unavailable(RuntimeException e) {
		log.warn("Upload failed, a dependency is unavailable: {}", e.getMessage(), e);
		return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("error", "media storage is unavailable"));
	}

}
