package com.instaklon.feed;

import com.instaklon.engagement.TrendingService;
import com.instaklon.follow.FollowRepository;
import com.instaklon.follow.FollowStatus;
import com.instaklon.post.Post;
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

	private final FollowRepository followRepository;
	private final PostRepository postRepository;
	private final PostService postService;
	private final TrendingService trendingService;

	public FeedService(FollowRepository followRepository, PostRepository postRepository, PostService postService,
			TrendingService trendingService) {
		this.followRepository = followRepository;
		this.postRepository = postRepository;
		this.postService = postService;
		this.trendingService = trendingService;
	}

	// Chronological: posts from accounts this user follows (user story 8).
	public List<PostResponse> getFeed(Long userId, int limit) {
		List<Long> followeeIds = followRepository.findByFollowerIdAndStatus(userId, FollowStatus.ACCEPTED).stream()
				.map(follow -> follow.getFolloweeId())
				.toList();

		if (followeeIds.isEmpty()) {
			return List.of();
		}

		List<Post> posts = postRepository
				.findByUserIdInAndStatusOrderByCreatedAtDesc(followeeIds, PostStatus.PUBLISHED, PageRequest.of(0, limit));
		return postService.toResponses(posts, userId);
	}

	// Trending: most-liked posts regardless of who you follow (user story 9).
	public List<PostResponse> getDiscover(Long viewerId, int limit) {
		List<Long> topIds = trendingService.topPostIds(limit);
		if (topIds.isEmpty()) {
			return List.of();
		}

		Map<Long, Post> postsById = postRepository.findByIdInAndStatus(topIds, PostStatus.PUBLISHED).stream()
				.collect(Collectors.toMap(Post::getId, post -> post));

		List<Post> posts = topIds.stream()
				.map(postsById::get)
				.filter(Objects::nonNull)
				.toList();
		return postService.toResponses(posts, viewerId);
	}

}
