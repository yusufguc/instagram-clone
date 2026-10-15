package com.instaklon.profile;

import com.instaklon.common.NotFoundException;
import com.instaklon.common.Paging;
import com.instaklon.follow.Follow;
import com.instaklon.follow.FollowRepository;
import com.instaklon.follow.FollowStatus;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostService;
import com.instaklon.post.PostStatus;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.profile.dto.ProfileResponse;
import com.instaklon.profile.dto.Relationship;
import com.instaklon.user.User;
import com.instaklon.user.UserRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class ProfileService {

	private final UserRepository userRepository;
	private final FollowRepository followRepository;
	private final PostRepository postRepository;
	private final PostService postService;

	public ProfileService(UserRepository userRepository, FollowRepository followRepository,
			PostRepository postRepository, PostService postService) {
		this.userRepository = userRepository;
		this.followRepository = followRepository;
		this.postRepository = postRepository;
		this.postService = postService;
	}

	public ProfileResponse getProfile(Long profileId, Long viewerId) {
		User user = findUser(profileId);
		Relationship relationship = relationship(profileId, viewerId);
		boolean canViewPosts = canViewPosts(user, relationship);
		long postCount = relationship == Relationship.SELF ? postRepository.countByUserId(profileId)
				: postRepository.countByUserIdAndStatus(profileId, PostStatus.PUBLISHED);

		return new ProfileResponse(user.getId(), user.getUsername(), user.isPrivateAccount(), user.getCreatedAt(),
				postCount,
				followRepository.countByFolloweeIdAndStatus(profileId, FollowStatus.ACCEPTED),
				followRepository.countByFollowerIdAndStatus(profileId, FollowStatus.ACCEPTED),
				relationship, canViewPosts);
	}

	public List<PostResponse> getPosts(Long profileId, Long viewerId, int limit, Long before) {
		User user = findUser(profileId);
		Relationship relationship = relationship(profileId, viewerId);
		if (!canViewPosts(user, relationship)) {
			return List.of();
		}
		PageRequest page = PageRequest.of(0, Paging.clamp(limit));
		long upper = Paging.before(before);
		// Only the owner sees posts that are not (yet) published.
		List<Post> posts = relationship == Relationship.SELF
				? postRepository.findByUserIdAndIdLessThanOrderByIdDesc(profileId, upper, page)
				: postRepository.findByUserIdAndStatusAndIdLessThanOrderByIdDesc(profileId, PostStatus.PUBLISHED, upper, page);
		return postService.toResponses(posts, viewerId);
	}

	private boolean canViewPosts(User user, Relationship relationship) {
		return !user.isPrivateAccount() || relationship == Relationship.SELF || relationship == Relationship.FOLLOWING;
	}

	private Relationship relationship(Long profileId, Long viewerId) {
		if (profileId.equals(viewerId)) {
			return Relationship.SELF;
		}
		return followRepository.findByFollowerIdAndFolloweeId(viewerId, profileId)
				.map(Follow::getStatus)
				.map(status -> status == FollowStatus.ACCEPTED ? Relationship.FOLLOWING : Relationship.REQUESTED)
				.orElse(Relationship.NONE);
	}

	private User findUser(Long id) {
		return userRepository.findById(id).orElseThrow(() -> new NotFoundException("user not found: " + id));
	}

}
