package com.instaklon.post;

import com.instaklon.follow.Follow;
import com.instaklon.follow.FollowRepository;
import com.instaklon.follow.FollowStatus;
import com.instaklon.user.User;
import com.instaklon.user.UserRepository;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Who may see a post (and so like or comment on it): its author always; everyone else
 * only if it is published and its author's account is public or they follow it with an
 * accepted request. A pending request is not a follow, and an existing follow stays valid
 * when the author later makes the account private.
 */
@Component
public class PostAccessPolicy {

	private final UserRepository userRepository;
	private final FollowRepository followRepository;

	public PostAccessPolicy(UserRepository userRepository, FollowRepository followRepository) {
		this.userRepository = userRepository;
		this.followRepository = followRepository;
	}

	public boolean canView(Post post, Long viewerId) {
		if (post.getUserId().equals(viewerId)) {
			return true;
		}
		if (post.getStatus() != PostStatus.PUBLISHED) {
			return false;
		}
		// An author that cannot be found is treated as private rather than public.
		boolean authorIsPrivate = userRepository.findById(post.getUserId()).map(User::isPrivateAccount).orElse(true);
		return !authorIsPrivate || followsWithAcceptedRequest(viewerId, post.getUserId());
	}

	/** The same rule for a whole list, with a fixed number of queries. */
	public List<Post> visibleTo(Long viewerId, List<Post> posts) {
		Set<Long> authorIds = posts.stream().map(Post::getUserId).collect(Collectors.toSet());
		Set<Long> privateAuthors = userRepository.findAllById(authorIds).stream()
				.filter(User::isPrivateAccount)
				.map(User::getId)
				.collect(Collectors.toSet());
		Set<Long> followed = privateAuthors.isEmpty() ? Set.of()
				: followRepository.findByFollowerIdAndStatus(viewerId, FollowStatus.ACCEPTED).stream()
						.map(Follow::getFolloweeId)
						.collect(Collectors.toSet());

		return posts.stream()
				.filter(post -> post.getUserId().equals(viewerId)
						|| (post.getStatus() == PostStatus.PUBLISHED
								&& (!privateAuthors.contains(post.getUserId()) || followed.contains(post.getUserId()))))
				.toList();
	}

	private boolean followsWithAcceptedRequest(Long followerId, Long followeeId) {
		return followRepository.findByFollowerIdAndFolloweeId(followerId, followeeId)
				.filter(follow -> follow.getStatus() == FollowStatus.ACCEPTED)
				.isPresent();
	}

}
