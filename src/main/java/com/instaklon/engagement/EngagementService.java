package com.instaklon.engagement;

import com.instaklon.common.BadRequestException;
import com.instaklon.common.ConflictException;
import com.instaklon.common.NotFoundException;
import com.instaklon.engagement.dto.CommentResponse;
import com.instaklon.engagement.dto.LikeResponse;
import com.instaklon.notification.NotificationPublisher;
import com.instaklon.notification.NotificationType;
import com.instaklon.notification.event.NotificationEvent;
import com.instaklon.post.Post;
import com.instaklon.post.PostAccessPolicy;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class EngagementService {

	private final LikeRepository likeRepository;
	private final CommentRepository commentRepository;
	private final PostRepository postRepository;
	private final TrendingService trendingService;
	private final NotificationPublisher notificationPublisher;
	private final PostAccessPolicy accessPolicy;

	public EngagementService(LikeRepository likeRepository, CommentRepository commentRepository,
			PostRepository postRepository, TrendingService trendingService,
			NotificationPublisher notificationPublisher, PostAccessPolicy accessPolicy) {
		this.likeRepository = likeRepository;
		this.commentRepository = commentRepository;
		this.postRepository = postRepository;
		this.trendingService = trendingService;
		this.notificationPublisher = notificationPublisher;
		this.accessPolicy = accessPolicy;
	}

	@Transactional
	public LikeResponse like(Long postId, Long userId) {
		Post post = requirePublishedPost(postId, userId);

		if (likeRepository.findByPostIdAndUserId(postId, userId).isPresent()) {
			throw new ConflictException("already liked: " + postId);
		}

		likeRepository.save(Like.builder().postId(post.getId()).userId(userId).build());
		trendingService.incrementScore(postId);

		if (!post.getUserId().equals(userId)) {
			notificationPublisher.publish(
					new NotificationEvent(NotificationType.LIKE, post.getUserId(), userId, postId));
		}

		return new LikeResponse(true, likeRepository.countByPostId(postId));
	}

	@Transactional
	public LikeResponse unlike(Long postId, Long userId) {
		Like like = likeRepository.findByPostIdAndUserId(postId, userId)
				.orElseThrow(() -> new NotFoundException("like not found for post: " + postId));

		likeRepository.delete(like);
		trendingService.decrementScore(postId);

		return new LikeResponse(false, likeRepository.countByPostId(postId));
	}

	public CommentResponse addComment(Long postId, Long userId, String body) {
		Post post = requirePublishedPost(postId, userId);

		Comment comment = Comment.builder().postId(postId).userId(userId).body(body).build();
		CommentResponse response = toResponse(commentRepository.save(comment));

		if (!post.getUserId().equals(userId)) {
			notificationPublisher.publish(
					new NotificationEvent(NotificationType.COMMENT, post.getUserId(), userId, postId));
		}

		return response;
	}

	public List<CommentResponse> getComments(Long postId, Long viewerId) {
		findVisiblePost(postId, viewerId);
		return commentRepository.findByPostIdOrderByCreatedAtAsc(postId).stream()
				.map(this::toResponse)
				.toList();
	}

	// A post the viewer may not see is a 404, the same as one that does not exist.
	private Post findVisiblePost(Long postId, Long viewerId) {
		return postRepository.findById(postId)
				.filter(post -> accessPolicy.canView(post, viewerId))
				.orElseThrow(() -> new NotFoundException("post not found: " + postId));
	}

	private Post requirePublishedPost(Long postId, Long viewerId) {
		Post post = findVisiblePost(postId, viewerId);
		if (post.getStatus() != PostStatus.PUBLISHED) {
			throw new BadRequestException("post is not published: " + postId);
		}
		return post;
	}

	private CommentResponse toResponse(Comment comment) {
		return new CommentResponse(comment.getId(), comment.getPostId(), comment.getUserId(), comment.getBody(),
				comment.getCreatedAt());
	}

}
