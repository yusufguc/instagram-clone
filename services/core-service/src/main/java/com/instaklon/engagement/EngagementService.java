package com.instaklon.engagement;

import com.instaklon.common.BadRequestException;
import com.instaklon.common.ConflictException;
import com.instaklon.common.NotFoundException;
import com.instaklon.common.Paging;
import com.instaklon.engagement.dto.CommentResponse;
import com.instaklon.engagement.dto.LikeResponse;
import com.instaklon.notification.NotificationPublisher;
import com.instaklon.events.notification.NotificationType;
import com.instaklon.events.notification.NotificationEvent;
import com.instaklon.post.Post;
import com.instaklon.post.PostAccessPolicy;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import com.instaklon.user.User;
import com.instaklon.user.UserRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class EngagementService {

	private final LikeRepository likeRepository;
	private final CommentRepository commentRepository;
	private final PostRepository postRepository;
	private final TrendingService trendingService;
	private final NotificationPublisher notificationPublisher;
	private final PostAccessPolicy accessPolicy;
	private final UserRepository userRepository;

	public EngagementService(LikeRepository likeRepository, CommentRepository commentRepository,
			PostRepository postRepository, TrendingService trendingService,
			NotificationPublisher notificationPublisher, PostAccessPolicy accessPolicy,
			UserRepository userRepository) {
		this.likeRepository = likeRepository;
		this.commentRepository = commentRepository;
		this.postRepository = postRepository;
		this.trendingService = trendingService;
		this.notificationPublisher = notificationPublisher;
		this.accessPolicy = accessPolicy;
		this.userRepository = userRepository;
	}

	@Transactional
	public LikeResponse like(Long postId, Long userId) {
		Post post = requirePublishedPost(postId, userId);

		if (likeRepository.findByPostIdAndUserId(postId, userId).isPresent()) {
			throw new ConflictException("already liked: " + postId);
		}

		// Two requests can both pass the check above; the unique constraint refuses the second, and that is a conflict.
		try {
			likeRepository.save(Like.builder().postId(post.getId()).userId(userId).build());
		}
		catch (DataIntegrityViolationException e) {
			throw new ConflictException("already liked: " + postId);
		}
		trendingService.incrementScore(postId);

		if (!post.getUserId().equals(userId)) {
			notificationPublisher.publish(
					new NotificationEvent(NotificationType.LIKE, post.getUserId(), userId, postId));
		}

		return new LikeResponse(true, likeRepository.countByPostId(postId));
	}

	@Transactional
	public LikeResponse unlike(Long postId, Long userId) {
		// One statement that says how many rows it removed: of two concurrent requests only one removes the like (and
		// lowers the score), the other finds nothing, instead of both finding it and the second delete failing.
		if (likeRepository.deleteByPostIdAndUserId(postId, userId) == 0) {
			throw new NotFoundException("like not found for post: " + postId);
		}
		trendingService.decrementScore(postId);

		return new LikeResponse(false, likeRepository.countByPostId(postId));
	}

	// The comment and its notification (outbox row) commit together or not at all, as in like().
	@Transactional
	public CommentResponse addComment(Long postId, Long userId, String body) {
		Post post = requirePublishedPost(postId, userId);

		Comment comment = Comment.builder().postId(postId).userId(userId).body(body).build();
		CommentResponse response = toResponses(List.of(commentRepository.save(comment))).get(0);

		if (!post.getUserId().equals(userId)) {
			notificationPublisher.publish(
					new NotificationEvent(NotificationType.COMMENT, post.getUserId(), userId, postId));
		}

		return response;
	}

	// A page of the newest comments older than `before`, shown oldest first: reading starts at the bottom
	// (the latest) and "earlier comments" walks upwards, so a comment arriving meanwhile never shifts a page.
	public List<CommentResponse> getComments(Long postId, Long viewerId, int limit, Long before) {
		findVisiblePost(postId, viewerId);
		List<Comment> newestFirst = commentRepository.findByPostIdAndIdLessThanOrderByIdDesc(postId, Paging.before(before),
				PageRequest.of(0, Paging.clamp(limit)));
		List<Comment> oldestFirst = new ArrayList<>(newestFirst);
		Collections.reverse(oldestFirst);
		return toResponses(oldestFirst);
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

	// One query for all authors, not one per comment.
	private List<CommentResponse> toResponses(List<Comment> comments) {
		Map<Long, String> usernames = userRepository
				.findAllById(comments.stream().map(Comment::getUserId).distinct().toList()).stream()
				.collect(Collectors.toMap(User::getId, User::getUsername));
		return comments.stream()
				.map(c -> new CommentResponse(c.getId(), c.getPostId(), c.getUserId(), usernames.get(c.getUserId()),
						c.getBody(), c.getCreatedAt()))
				.toList();
	}

}
