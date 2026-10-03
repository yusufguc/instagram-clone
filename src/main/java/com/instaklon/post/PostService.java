package com.instaklon.post;

import com.instaklon.common.BadRequestException;
import com.instaklon.common.NotFoundException;
import com.instaklon.media.MediaService;
import com.instaklon.media.UploadedMedia;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.post.event.PostUploadedEvent;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class PostService {

	public static final String POST_UPLOADED_TOPIC = "post-uploaded";
	private static final int MAX_CAPTION_LENGTH = 2200;

	private final PostRepository postRepository;
	private final KafkaTemplate<String, Object> kafkaTemplate;
	private final MediaService mediaService;

	public PostService(PostRepository postRepository, KafkaTemplate<String, Object> kafkaTemplate,
			MediaService mediaService) {
		this.postRepository = postRepository;
		this.kafkaTemplate = kafkaTemplate;
		this.mediaService = mediaService;
	}

	public PostResponse createPost(Long userId, String caption, MultipartFile image) {
		validateCaption(caption);
		UploadedMedia media = mediaService.upload(image);

		Post post = Post.builder()
				.userId(userId)
				.caption(caption)
				.status(PostStatus.PENDING)
				.mediaKey(media.mediaKey())
				.thumbnailKey(media.thumbnailKey())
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

	private void validateCaption(String caption) {
		if (caption == null || caption.isBlank()) {
			throw new BadRequestException("caption must not be blank");
		}
		if (caption.length() > MAX_CAPTION_LENGTH) {
			throw new BadRequestException("caption must be at most " + MAX_CAPTION_LENGTH + " characters");
		}
	}

	private PostResponse toResponse(Post post) {
		String imageUrl = post.getMediaKey() != null ? mediaService.presignedUrl(post.getMediaKey()) : null;
		String thumbnailUrl = post.getThumbnailKey() != null ? mediaService.presignedUrl(post.getThumbnailKey()) : null;
		return new PostResponse(post.getId(), post.getUserId(), post.getCaption(), post.getStatus(),
				imageUrl, thumbnailUrl, post.getCreatedAt());
	}

}
