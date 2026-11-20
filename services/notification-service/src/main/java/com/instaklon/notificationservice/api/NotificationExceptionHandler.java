package com.instaklon.notificationservice.api;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

/** Same statuses and body shape as the monolith's handler, which the frontend already understands. */
@RestControllerAdvice
class NotificationExceptionHandler {

	@ExceptionHandler(NotificationNotFoundException.class)
	ResponseEntity<Map<String, String>> notFound(NotificationNotFoundException e) {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", e.getMessage()));
	}

	@ExceptionHandler(NotificationForbiddenException.class)
	ResponseEntity<Map<String, String>> forbidden(NotificationForbiddenException e) {
		return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", e.getMessage()));
	}

}
