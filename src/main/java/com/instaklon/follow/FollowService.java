package com.instaklon.follow;

import com.instaklon.common.ConflictException;
import com.instaklon.common.ForbiddenException;
import com.instaklon.common.NotFoundException;
import com.instaklon.follow.dto.FollowRequestResponse;
import com.instaklon.follow.dto.FollowResponse;
import com.instaklon.notification.NotificationPublisher;
import com.instaklon.notification.NotificationType;
import com.instaklon.notification.event.NotificationEvent;
import com.instaklon.user.User;
import com.instaklon.user.UserRepository;
import com.instaklon.user.dto.UserSummaryResponse;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class FollowService {

	private final FollowRepository followRepository;
	private final UserRepository userRepository;
	private final NotificationPublisher notificationPublisher;

	public FollowService(FollowRepository followRepository, UserRepository userRepository,
			NotificationPublisher notificationPublisher) {
		this.followRepository = followRepository;
		this.userRepository = userRepository;
		this.notificationPublisher = notificationPublisher;
	}

	public FollowResponse follow(Long followerId, Long followeeId) {
		if (followerId.equals(followeeId)) {
			throw new ConflictException("cannot follow yourself");
		}

		User followee = userRepository.findById(followeeId)
				.orElseThrow(() -> new NotFoundException("user not found: " + followeeId));

		followRepository.findByFollowerIdAndFolloweeId(followerId, followeeId).ifPresent(existing -> {
			throw new ConflictException("already following or requested: " + followeeId);
		});

		boolean autoAccepted = !followee.isPrivateAccount();
		Follow follow = Follow.builder()
				.followerId(followerId)
				.followeeId(followeeId)
				.status(autoAccepted ? FollowStatus.ACCEPTED : FollowStatus.PENDING)
				.build();
		Follow saved = followRepository.save(follow);

		if (autoAccepted) {
			notificationPublisher.publish(new NotificationEvent(NotificationType.FOLLOW, followeeId, followerId, null));
		}

		return toResponse(saved);
	}

	public List<FollowRequestResponse> getPendingRequests(Long followeeId) {
		return followRepository.findByFolloweeIdAndStatus(followeeId, FollowStatus.PENDING).stream()
				.map(follow -> {
					User follower = userRepository.findById(follow.getFollowerId())
							.orElseThrow(() -> new NotFoundException("user not found: " + follow.getFollowerId()));
					return new FollowRequestResponse(follow.getId(), follower.getId(), follower.getUsername(),
							follow.getCreatedAt());
				})
				.toList();
	}

	public List<UserSummaryResponse> getFollowers(Long targetUserId, Long requesterId) {
		assertListVisible(targetUserId, requesterId);
		return followRepository.findByFolloweeIdAndStatus(targetUserId, FollowStatus.ACCEPTED).stream()
				.map(follow -> toSummary(follow.getFollowerId()))
				.toList();
	}

	public List<UserSummaryResponse> getFollowing(Long targetUserId, Long requesterId) {
		assertListVisible(targetUserId, requesterId);
		return followRepository.findByFollowerIdAndStatus(targetUserId, FollowStatus.ACCEPTED).stream()
				.map(follow -> toSummary(follow.getFolloweeId()))
				.toList();
	}

	// Follower/following lists of a private account are visible only to the
	// account owner; public accounts' lists are visible to anyone.
	private void assertListVisible(Long targetUserId, Long requesterId) {
		if (targetUserId.equals(requesterId)) {
			return;
		}
		User target = userRepository.findById(targetUserId)
				.orElseThrow(() -> new NotFoundException("user not found: " + targetUserId));
		if (target.isPrivateAccount()) {
			throw new ForbiddenException("this account's follow lists are private");
		}
	}

	private UserSummaryResponse toSummary(Long userId) {
		User user = userRepository.findById(userId)
				.orElseThrow(() -> new NotFoundException("user not found: " + userId));
		return new UserSummaryResponse(user.getId(), user.getUsername(), user.isPrivateAccount(), user.getCreatedAt());
	}

	public FollowResponse approve(Long requestId, Long actingUserId) {
		Follow follow = getOwnedPendingRequest(requestId, actingUserId);
		follow.setStatus(FollowStatus.ACCEPTED);
		Follow saved = followRepository.save(follow);

		notificationPublisher.publish(
				new NotificationEvent(NotificationType.FOLLOW, follow.getFolloweeId(), follow.getFollowerId(), null));

		return toResponse(saved);
	}

	public void reject(Long requestId, Long actingUserId) {
		Follow follow = getOwnedPendingRequest(requestId, actingUserId);
		followRepository.delete(follow);
	}

	private Follow getOwnedPendingRequest(Long requestId, Long actingUserId) {
		Follow follow = followRepository.findById(requestId)
				.orElseThrow(() -> new NotFoundException("follow request not found: " + requestId));
		if (!follow.getFolloweeId().equals(actingUserId)) {
			throw new ForbiddenException("not your follow request: " + requestId);
		}
		return follow;
	}

	private FollowResponse toResponse(Follow follow) {
		return new FollowResponse(follow.getId(), follow.getFollowerId(), follow.getFolloweeId(), follow.getStatus());
	}

}
