package com.instaklon.engagement;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;

/**
 * Keeps a Redis sorted set (ZSET) of post IDs scored by like count, so
 * "top N trending posts" is an O(log N) range read instead of a sort over
 * the whole posts table on every Discover request.
 */
@Service
public class TrendingService {

	private static final String TRENDING_KEY = "trending:posts";

	private final StringRedisTemplate redisTemplate;

	public TrendingService(StringRedisTemplate redisTemplate) {
		this.redisTemplate = redisTemplate;
	}

	public void incrementScore(Long postId) {
		redisTemplate.opsForZSet().incrementScore(TRENDING_KEY, postId.toString(), 1);
	}

	public void decrementScore(Long postId) {
		redisTemplate.opsForZSet().incrementScore(TRENDING_KEY, postId.toString(), -1);
		// A post whose last like was taken back is not trending any more. Removing by score
		// range (rather than "if this one is 0") stays correct if a like lands in between:
		// that member's score is 1 by then and survives, or it is simply recreated.
		redisTemplate.opsForZSet().removeRangeByScore(TRENDING_KEY, Double.NEGATIVE_INFINITY, 0);
	}

	public List<Long> topPostIds(int limit) {
		Set<String> ids = redisTemplate.opsForZSet().reverseRange(TRENDING_KEY, 0, limit - 1L);
		if (ids == null) {
			return List.of();
		}
		return ids.stream().map(Long::valueOf).toList();
	}

}
