package com.instaklon.engagement;

import com.instaklon.post.PostEngagementStats;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class EngagementStats implements PostEngagementStats {

	private final LikeRepository likeRepository;
	private final CommentRepository commentRepository;

	public EngagementStats(LikeRepository likeRepository, CommentRepository commentRepository) {
		this.likeRepository = likeRepository;
		this.commentRepository = commentRepository;
	}

	@Override
	public Map<Long, Long> likeCounts(Collection<Long> postIds) {
		return postIds.isEmpty() ? Map.of() : toMap(likeRepository.countByPostIds(postIds));
	}

	@Override
	public Set<Long> likedByViewer(Long viewerId, Collection<Long> postIds) {
		return postIds.isEmpty() ? Set.of() : new HashSet<>(likeRepository.findLikedPostIds(viewerId, postIds));
	}

	@Override
	public Map<Long, Long> commentCounts(Collection<Long> postIds) {
		return postIds.isEmpty() ? Map.of() : toMap(commentRepository.countByPostIds(postIds));
	}

	private static Map<Long, Long> toMap(List<PostCount> counts) {
		return counts.stream().collect(Collectors.toMap(PostCount::getPostId, PostCount::getTotal));
	}

}
