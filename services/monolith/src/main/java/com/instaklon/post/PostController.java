package com.instaklon.post;

import com.instaklon.common.security.UserPrincipal;
import com.instaklon.post.dto.CreatePostRequest;
import com.instaklon.post.dto.PostResponse;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/posts")
public class PostController {

	private final PostService postService;

	public PostController(PostService postService) {
		this.postService = postService;
	}

	/**
	 * The way to create a post since ADR-0014 step 5: the photo was uploaded to media-service ({@code POST /api/media}), and
	 * this takes the key it returned.
	 */
	@Operation(summary = "Create a post from a photo already uploaded to media-service")
	@PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<PostResponse> createPost(@AuthenticationPrincipal UserPrincipal principal,
			@RequestBody CreatePostRequest request) {
		return ResponseEntity.status(HttpStatus.CREATED)
				.body(postService.createPostFromKey(principal.getUserId(), request.mediaKey(), request.caption()));
	}

	/**
	 * The photo's bytes through the monolith, as before step 5. Deprecated: it stays only until step 6 removes the
	 * monolith's media code, and nothing in the frontend or the benchmark calls it any more.
	 *
	 * @deprecated upload to {@code POST /api/media} and create the post with {@link #createPost}
	 */
	@Deprecated
	@Operation(summary = "Create a post by uploading the photo through the monolith (deprecated, removed in ADR-0014 step 6)")
	@PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ResponseEntity<PostResponse> createPostWithUpload(@AuthenticationPrincipal UserPrincipal principal,
			@RequestPart("caption") String caption,
			@RequestPart("image") MultipartFile image) {
		return ResponseEntity.status(HttpStatus.CREATED)
				.body(postService.createPost(principal.getUserId(), caption, image));
	}

	@GetMapping("/{id}")
	public PostResponse getPost(@AuthenticationPrincipal UserPrincipal principal, @PathVariable Long id) {
		return postService.getPost(id, principal.getUserId());
	}

}
