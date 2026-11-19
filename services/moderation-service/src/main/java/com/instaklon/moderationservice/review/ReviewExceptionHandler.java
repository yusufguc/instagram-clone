package com.instaklon.moderationservice.review;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

/** Same statuses and body shape as the monolith's handler, which the frontend already understands. */
@RestControllerAdvice
class ReviewExceptionHandler {

	@ExceptionHandler(ReviewNotFoundException.class)
	ResponseEntity<Map<String, String>> notFound(ReviewNotFoundException e) {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", e.getMessage()));
	}

	@ExceptionHandler(ReviewConflictException.class)
	ResponseEntity<Map<String, String>> conflict(ReviewConflictException e) {
		return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
	}

}
