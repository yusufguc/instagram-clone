package com.instaklon.follow;

import com.instaklon.common.ConflictException;
import com.instaklon.common.ForbiddenException;
import com.instaklon.common.NotFoundException;
import com.instaklon.common.Paging;
import com.instaklon.follow.dto.FollowListEntryResponse;
import com.instaklon.follow.dto.FollowRequestResponse;
import com.instaklon.follow.dto.PendingCountResponse;
import com.instaklon.follow.dto.FollowResponse;
import com.instaklon.notification.NotificationPublisher;
import com.instaklon.events.notification.NotificationType;
import com.instaklon.events.notification.NotificationEvent;
import com.instaklon.user.User;
import com.instaklon.user.UserRepository;
import com.instaklon.user.dto.UserSummaryResponse;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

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

	// One transaction: the follow row and its notification (outbox row) commit together or not at all.
	@Transactional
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

	// Ends an accepted follow or withdraws a pending request.
	public void unfollow(Long followerId, Long followeeId) {
		Follow follow = followRepository.findByFollowerIdAndFolloweeId(followerId, followeeId)
				.orElseThrow(() -> new NotFoundException("not following user: " + followeeId));
		followRepository.delete(follow);
	}

	public PendingCountResponse countPendingRequests(Long followeeId) {
		return new PendingCountResponse(followRepository.countByFolloweeIdAndStatus(followeeId, FollowStatus.PENDING));
	}

	public List<FollowRequestResponse> getPendingRequests(Long followeeId) {
		List<Follow> pending = followRepository.findByFolloweeIdAndStatus(followeeId, FollowStatus.PENDING);
		Map<Long, User> followersById = usersById(pending.stream().map(Follow::getFollowerId).toList());

		// A follower core has not yet heard of (user-events is a moment behind, ADR-0017) has no username to show: it appears
		// once the event has arrived.
		return pending.stream()
				.filter(follow -> followersById.containsKey(follow.getFollowerId()))
				.map(follow -> {
					User follower = followersById.get(follow.getFollowerId());
					return new FollowRequestResponse(follow.getId(), follower.getId(), follower.getUsername(),
							follow.getCreatedAt());
				})
				.toList();
	}

	// Newest follow first, paged by follow id; `search` narrows by username (a plain substring, case-insensitive).
	public List<FollowListEntryResponse> getFollowers(Long targetUserId, Long requesterId, int limit, Long before, String search) {
		assertListVisible(targetUserId, requesterId);
		List<Follow> page = followRepository.findFollowersPage(targetUserId, FollowStatus.ACCEPTED, Paging.before(before),
				likePattern(search), PageRequest.of(0, Paging.clamp(limit)));
		return toEntries(page, Follow::getFollowerId);
	}

	public List<FollowListEntryResponse> getFollowing(Long targetUserId, Long requesterId, int limit, Long before, String search) {
		assertListVisible(targetUserId, requesterId);
		List<Follow> page = followRepository.findFollowingPage(targetUserId, FollowStatus.ACCEPTED, Paging.before(before),
				likePattern(search), PageRequest.of(0, Paging.clamp(limit)));
		return toEntries(page, Follow::getFolloweeId);
	}

	// What the user typed is text, not a pattern: % and _ must not act as wildcards.
	private static String likePattern(String search) {
		String text = search == null ? "" : search.trim().toLowerCase();
		return "%" + text.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
	}

	private List<FollowListEntryResponse> toEntries(List<Follow> follows, Function<Follow, Long> otherSide) {
		Map<Long, User> users = usersById(follows.stream().map(otherSide).toList());
		// Without foreign keys a follow may name a user whose event has not arrived yet; it is listed once it has.
		return follows.stream()
				.filter(follow -> users.containsKey(otherSide.apply(follow)))
				.map(follow -> {
					User user = users.get(otherSide.apply(follow));
					return new FollowListEntryResponse(user.getId(), user.getUsername(), user.isPrivateAccount(),
							user.getCreatedAt(), follow.getId());
				})
				.toList();
	}

	// A private account's follower/following lists are open to the owner and to
	// approved followers (a pending request does not count); public accounts' lists
	// are open to anyone.
	private void assertListVisible(Long targetUserId, Long requesterId) {
		if (targetUserId.equals(requesterId)) {
			return;
		}
		User target = userRepository.findById(targetUserId)
				.orElseThrow(() -> new NotFoundException("user not found: " + targetUserId));
		if (target.isPrivateAccount() && !followsWithAcceptedRequest(requesterId, targetUserId)) {
			throw new ForbiddenException("this account's follow lists are private");
		}
	}

	private boolean followsWithAcceptedRequest(Long followerId, Long followeeId) {
		return followRepository.findByFollowerIdAndFolloweeId(followerId, followeeId)
				.map(follow -> follow.getStatus() == FollowStatus.ACCEPTED)
				.orElse(false);
	}

	private Map<Long, User> usersById(List<Long> userIds) {
		return userRepository.findAllById(userIds.stream().distinct().toList()).stream()
				.collect(Collectors.toMap(User::getId, user -> user));
	}

	// Same transaction for the status change and both notifications.
	@Transactional
	public FollowResponse approve(Long requestId, Long actingUserId) {
		Follow follow = getOwnedPendingRequest(requestId, actingUserId);
		follow.setStatus(FollowStatus.ACCEPTED);
		Follow saved = followRepository.save(follow);
		notificationPublisher.publish(
				new NotificationEvent(NotificationType.FOLLOW, follow.getFolloweeId(), follow.getFollowerId(), null));
		// Only an approval is announced to the requester; a rejection is silent.
		notificationPublisher.publish(new NotificationEvent(NotificationType.FOLLOW_ACCEPTED, follow.getFollowerId(),
				follow.getFolloweeId(), null));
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
		// An accepted follow is no longer a request: answering it again must neither notify twice nor undo it.
		if (follow.getStatus() != FollowStatus.PENDING) {
			throw new NotFoundException("follow request not found: " + requestId);
		}
		return follow;
	}

	private FollowResponse toResponse(Follow follow) {
		return new FollowResponse(follow.getId(), follow.getFollowerId(), follow.getFolloweeId(), follow.getStatus());
	}

}
