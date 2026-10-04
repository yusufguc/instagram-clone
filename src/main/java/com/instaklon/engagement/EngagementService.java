package com.instaklon.engagement;

import com.instaklon.common.BadRequestException;
import com.instaklon.common.ConflictException;
import com.instaklon.common.NotFoundException;
import com.instaklon.engagement.dto.CommentResponse;
import com.instaklon.engagement.dto.LikeResponse;
import com.instaklon.post.Post;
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

	public EngagementService(LikeRepository likeRepository, CommentRepository commentRepository,
			PostRepository postRepository, TrendingService trendingService) {
		this.likeRepository = likeRepository;
		this.commentRepository = commentRepository;
		this.postRepository = postRepository;
		this.trendingService = trendingService;
	}

	@Transactional
	public LikeResponse like(Long postId, Long userId) {
		Post post = requirePublishedPost(postId);

		if (likeRepository.findByPostIdAndUserId(postId, userId).isPresent()) {
			throw new ConflictException("already liked: " + postId);
		}

		likeRepository.save(Like.builder().postId(post.getId()).userId(userId).build());
		trendingService.incrementScore(postId);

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
		requirePublishedPost(postId);

		Comment comment = Comment.builder().postId(postId).userId(userId).body(body).build();
		return toResponse(commentRepository.save(comment));
	}

	public List<CommentResponse> getComments(Long postId) {
		return commentRepository.findByPostIdOrderByCreatedAtAsc(postId).stream()
				.map(this::toResponse)
				.toList();
	}

	private Post requirePublishedPost(Long postId) {
		Post post = postRepository.findById(postId)
				.orElseThrow(() -> new NotFoundException("post not found: " + postId));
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
