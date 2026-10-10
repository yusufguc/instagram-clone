package com.instaklon.post;

import com.instaklon.common.security.UserPrincipal;
import com.instaklon.post.dto.PostResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/posts")
public class PostController {

	private final PostService postService;

	public PostController(PostService postService) {
		this.postService = postService;
	}

	@PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ResponseEntity<PostResponse> createPost(@AuthenticationPrincipal UserPrincipal principal,
			@RequestParam("caption") String caption,
			@RequestParam("image") MultipartFile image) {
		return ResponseEntity.status(HttpStatus.CREATED)
				.body(postService.createPost(principal.getUserId(), caption, image));
	}

	@GetMapping("/{id}")
	public PostResponse getPost(@AuthenticationPrincipal UserPrincipal principal, @PathVariable Long id) {
		return postService.getPost(id, principal.getUserId());
	}

}
