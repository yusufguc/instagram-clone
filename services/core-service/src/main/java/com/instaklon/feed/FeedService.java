package com.instaklon.feed;

import com.instaklon.common.Paging;
import com.instaklon.engagement.TrendingService;
import com.instaklon.follow.FollowRepository;
import com.instaklon.follow.FollowStatus;
import com.instaklon.post.Post;
import com.instaklon.post.PostAccessPolicy;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostService;
import com.instaklon.post.PostStatus;
import com.instaklon.post.dto.PostResponse;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
public class FeedService {

	private static final int DISCOVER_OVERFETCH = 3;

	private final FollowRepository followRepository;
	private final PostRepository postRepository;
	private final PostService postService;
	private final TrendingService trendingService;
	private final PostAccessPolicy accessPolicy;

	public FeedService(FollowRepository followRepository, PostRepository postRepository, PostService postService,
			TrendingService trendingService, PostAccessPolicy accessPolicy) {
		this.followRepository = followRepository;
		this.postRepository = postRepository;
		this.postService = postService;
		this.trendingService = trendingService;
		this.accessPolicy = accessPolicy;
	}

	// Chronological: posts from accounts this user follows (user story 8).
	public List<PostResponse> getFeed(Long userId, int limit, Long before) {
		List<Long> followeeIds = followRepository.findByFollowerIdAndStatus(userId, FollowStatus.ACCEPTED).stream()
				.map(follow -> follow.getFolloweeId())
				.toList();

		if (followeeIds.isEmpty()) {
			return List.of();
		}

		List<Post> posts = postRepository
				.findByUserIdInAndStatusAndIdLessThanOrderByIdDesc(followeeIds, PostStatus.PUBLISHED, Paging.before(before),
						PageRequest.of(0, Paging.clamp(limit)));
		return postService.toResponses(posts, userId);
	}

	// Trending: most-liked posts regardless of who you follow (user story 9).
	public List<PostResponse> getDiscover(Long viewerId, int requestedLimit) {
		int limit = Paging.clamp(requestedLimit);
		// Posts this viewer may not see are dropped after ranking, so ask for more than the limit
		// or a few hidden favourites would leave the list short.
		List<Long> topIds = trendingService.topPostIds((int) Math.min(limit * (long) DISCOVER_OVERFETCH, Integer.MAX_VALUE));
		if (topIds.isEmpty()) {
			return List.of();
		}

		Map<Long, Post> postsById = postRepository.findByIdInAndStatus(topIds, PostStatus.PUBLISHED).stream()
				.collect(Collectors.toMap(Post::getId, post -> post));

		List<Post> candidates = topIds.stream()
				.map(postsById::get)
				.filter(Objects::nonNull)
				.toList();
		List<Post> posts = accessPolicy.visibleTo(viewerId, candidates).stream().limit(limit).toList();
		return postService.toResponses(posts, viewerId);
	}

}
