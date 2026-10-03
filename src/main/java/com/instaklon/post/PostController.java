package com.instaklon.post;

import com.instaklon.common.security.UserPrincipal;
import com.instaklon.post.dto.CreatePostRequest;
import com.instaklon.post.dto.PostResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/posts")
public class PostController {

	private final PostService postService;

	public PostController(PostService postService) {
		this.postService = postService;
	}

	@PostMapping
	public ResponseEntity<PostResponse> createPost(@AuthenticationPrincipal UserPrincipal principal,
			@Valid @RequestBody CreatePostRequest request) {
		return ResponseEntity.status(HttpStatus.CREATED).body(postService.createPost(principal.getUserId(), request));
	}

	@GetMapping("/{id}")
	public PostResponse getPost(@PathVariable Long id) {
		return postService.getPost(id);
	}

}
