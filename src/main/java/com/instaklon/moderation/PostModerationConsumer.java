package com.instaklon.moderation;

import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostService;
import com.instaklon.post.PostStatus;
import com.instaklon.post.event.PostUploadedEvent;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class PostModerationConsumer {

	private final PostRepository postRepository;
	private final NsfwChecker nsfwChecker;

	public PostModerationConsumer(PostRepository postRepository, NsfwChecker nsfwChecker) {
		this.postRepository = postRepository;
		this.nsfwChecker = nsfwChecker;
	}

	@KafkaListener(topics = PostService.POST_UPLOADED_TOPIC)
	public void onPostUploaded(PostUploadedEvent event) {
		Post post = postRepository.findById(event.postId())
				.orElseThrow(() -> new IllegalStateException("post not found: " + event.postId()));

		NsfwVerdict verdict = nsfwChecker.check(post.getId());

		post.setStatus(switch (verdict) {
			case SAFE -> PostStatus.PUBLISHED;
			case FLAGGED -> PostStatus.FLAGGED;
			case REJECTED -> PostStatus.REJECTED;
		});

		postRepository.save(post);
	}

}
