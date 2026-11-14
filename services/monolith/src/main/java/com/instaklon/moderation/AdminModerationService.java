package com.instaklon.moderation;

import com.instaklon.common.ConflictException;
import com.instaklon.common.NotFoundException;
import com.instaklon.common.Paging;
import com.instaklon.moderation.dto.FlaggedCountResponse;
import com.instaklon.notification.NotificationPublisher;
import com.instaklon.events.notification.NotificationType;
import com.instaklon.events.notification.NotificationEvent;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostService;
import com.instaklon.post.PostStatus;
import com.instaklon.post.dto.PostResponse;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class AdminModerationService {

	private final PostRepository postRepository;
	private final ModerationDecisionRepository decisionRepository;
	private final PostService postService;
	private final NotificationPublisher notificationPublisher;

	public AdminModerationService(PostRepository postRepository, ModerationDecisionRepository decisionRepository,
			PostService postService, NotificationPublisher notificationPublisher) {
		this.postRepository = postRepository;
		this.decisionRepository = decisionRepository;
		this.postService = postService;
		this.notificationPublisher = notificationPublisher;
	}

	// Oldest first: the queue is worked in the order posts arrived.
	public List<PostResponse> getFlagged(Long adminId, int limit) {
		List<Post> flagged = postRepository.findByStatusOrderByCreatedAtAscIdAsc(PostStatus.FLAGGED,
				PageRequest.of(0, Paging.clamp(limit)));
		return postService.toResponses(flagged, adminId);
	}

	// Newest first: the most recent rejections, whether the model or an admin made them.
	public List<PostResponse> getRejected(Long adminId, int limit, Long before) {
		List<Post> rejected = postRepository.findByStatusAndIdLessThanOrderByIdDesc(PostStatus.REJECTED,
				Paging.before(before), PageRequest.of(0, Paging.clamp(limit)));
		return postService.toResponses(rejected, adminId);
	}

	public FlaggedCountResponse countFlagged() {
		return new FlaggedCountResponse(postRepository.countByStatus(PostStatus.FLAGGED));
	}

	@Transactional
	public void approve(Long postId, Long adminId) {
		decide(postId, adminId, PostStatus.PUBLISHED, ModerationDecision.Decision.APPROVED);
		// PUBLISHED is the expected outcome, so the author is not notified (as with a post that passes the check).
	}

	@Transactional
	public void reject(Long postId, Long adminId) {
		Post post = decide(postId, adminId, PostStatus.REJECTED, ModerationDecision.Decision.REJECTED);
		notificationPublisher.publish(
				new NotificationEvent(NotificationType.POST_REJECTED, post.getUserId(), null, post.getId()));
	}

	// Undoes a rejection (the model's or an admin's): publishes the post and tells its author, who was told it
	// had been rejected and would otherwise find it back without a word.
	@Transactional
	public void restore(Long postId, Long adminId) {
		Post post = decide(postId, adminId, PostStatus.REJECTED, PostStatus.PUBLISHED, ModerationDecision.Decision.RESTORED);
		notificationPublisher.publish(
				new NotificationEvent(NotificationType.POST_RESTORED, post.getUserId(), null, post.getId()));
	}

	private Post decide(Long postId, Long adminId, PostStatus to, ModerationDecision.Decision decision) {
		return decide(postId, adminId, PostStatus.FLAGGED, to, decision);
	}

	private Post decide(Long postId, Long adminId, PostStatus from, PostStatus to, ModerationDecision.Decision decision) {
		Post post = postRepository.findById(postId)
				.orElseThrow(() -> new NotFoundException("post not found: " + postId));
		// Only the caller whose update actually changed the row goes on; a concurrent second decision gets 0 rows.
		if (postRepository.transition(postId, from, to) == 0) {
			throw new ConflictException("post is not " + from.name().toLowerCase() + ": " + postId);
		}
		decisionRepository.save(ModerationDecision.builder().postId(postId).adminUserId(adminId).decision(decision).build());
		return post;
	}

}
