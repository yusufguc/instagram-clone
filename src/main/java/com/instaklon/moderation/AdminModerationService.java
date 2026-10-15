package com.instaklon.moderation;

import com.instaklon.common.ConflictException;
import com.instaklon.common.NotFoundException;
import com.instaklon.moderation.dto.FlaggedCountResponse;
import com.instaklon.notification.NotificationPublisher;
import com.instaklon.notification.NotificationType;
import com.instaklon.notification.event.NotificationEvent;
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

	private static final int MAX_QUEUE = 100;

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
				PageRequest.of(0, Math.max(1, Math.min(limit, MAX_QUEUE))));
		return postService.toResponses(flagged, adminId);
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

	private Post decide(Long postId, Long adminId, PostStatus to, ModerationDecision.Decision decision) {
		Post post = postRepository.findById(postId)
				.orElseThrow(() -> new NotFoundException("post not found: " + postId));
		// Only the caller whose update actually changed the row goes on; a concurrent second decision gets 0 rows.
		if (postRepository.transition(postId, PostStatus.FLAGGED, to) == 0) {
			throw new ConflictException("post is not awaiting review: " + postId);
		}
		decisionRepository.save(ModerationDecision.builder().postId(postId).adminUserId(adminId).decision(decision).build());
		return post;
	}

}
