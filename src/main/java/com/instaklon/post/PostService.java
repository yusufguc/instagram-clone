package com.instaklon.post;

import com.instaklon.common.NotFoundException;
import com.instaklon.post.dto.CreatePostRequest;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.post.event.PostUploadedEvent;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

@Service
public class PostService {

	public static final String POST_UPLOADED_TOPIC = "post-uploaded";

	private final PostRepository postRepository;
	private final KafkaTemplate<String, Object> kafkaTemplate;

	public PostService(PostRepository postRepository, KafkaTemplate<String, Object> kafkaTemplate) {
		this.postRepository = postRepository;
		this.kafkaTemplate = kafkaTemplate;
	}

	public PostResponse createPost(Long userId, CreatePostRequest request) {
		Post post = Post.builder()
				.userId(userId)
				.caption(request.caption())
				.status(PostStatus.PENDING)
				.build();
		Post saved = postRepository.save(post);

		// Published after the row is committed-visible in this transaction's connection;
		// the moderation consumer re-reads from Postgres, so ordering here is not critical.
		kafkaTemplate.send(POST_UPLOADED_TOPIC, saved.getId().toString(), new PostUploadedEvent(saved.getId()));

		return toResponse(saved);
	}

	public PostResponse getPost(Long id) {
		Post post = postRepository.findById(id)
				.orElseThrow(() -> new NotFoundException("post not found: " + id));
		return toResponse(post);
	}

	private PostResponse toResponse(Post post) {
		return new PostResponse(post.getId(), post.getUserId(), post.getCaption(), post.getStatus(), post.getCreatedAt());
	}

}
