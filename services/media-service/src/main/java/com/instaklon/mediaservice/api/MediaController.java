package com.instaklon.mediaservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** The browser's upload (ADR-0014 step 5); the gateway routes /api/media/** here. */
@RestController
@RequestMapping("/api/media")
public class MediaController {

	private final UploadService uploads;

	public MediaController(UploadService uploads) {
		this.uploads = uploads;
	}

	/** The method name is the operation id of the API document, which the frontend's generated client calls it by. */
	@Operation(summary = "Upload a photo; the returned mediaKey is what POST /api/posts takes")
	@ApiResponse(responseCode = "201", description = "Stored; the key to create the post with")
	@ApiResponse(responseCode = "503", description = "All upload slots are taken (Retry-After: 2) or storage is unavailable; try again",
			headers = @Header(name = "Retry-After", description = "Seconds to wait; only when the service is busy"),
			// The body is {"error": "..."}, as for every error here; not an UploadResponse, which springdoc would assume.
			content = @Content)
	@PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ResponseEntity<UploadResponse> uploadMedia(@AuthenticationPrincipal Jwt user, @RequestPart("image") MultipartFile image) {
		// identity-service puts the user id in the token's subject.
		return ResponseEntity.status(HttpStatus.CREATED).body(uploads.upload(image, Long.parseLong(user.getSubject())));
	}

}
