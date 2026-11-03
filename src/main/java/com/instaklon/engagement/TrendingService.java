package com.instaklon.engagement;

import com.instaklon.common.RedisFailures;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import org.springframework.data.redis.core.ZSetOperations;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Keeps a Redis sorted set (ZSET) of post IDs scored by like count, so
 * "top N trending posts" is an O(log N) range read instead of a sort over
 * the whole posts table on every Discover request.
 */
@Service
public class TrendingService {

	private static final String TRENDING_KEY = "trending:posts";
	private static final String REBUILD_KEY = "trending:posts:rebuild";
	private static final int REBUILD_BATCH = 1000;

	private final StringRedisTemplate redisTemplate;

	public TrendingService(StringRedisTemplate redisTemplate) {
		this.redisTemplate = redisTemplate;
	}

	// The ranking is a convenience on top of the likes table: when Redis is down the like itself must still go
	// through, so a failed update is reported and skipped (Discover then lags until the posts are liked again).
	public void incrementScore(Long postId) {
		try {
			redisTemplate.opsForZSet().incrementScore(TRENDING_KEY, postId.toString(), 1);
		}
		catch (RuntimeException e) {
			RedisFailures.report("raising a post's trending score", e);
		}
	}

	public void decrementScore(Long postId) {
		try {
			redisTemplate.opsForZSet().incrementScore(TRENDING_KEY, postId.toString(), -1);
			// A post whose last like was taken back is not trending any more. Removing by score
			// range (rather than "if this one is 0") stays correct if a like lands in between:
			// that member's score is 1 by then and survives, or it is simply recreated.
			redisTemplate.opsForZSet().removeRangeByScore(TRENDING_KEY, Double.NEGATIVE_INFINITY, 0);
		}
		catch (RuntimeException e) {
			RedisFailures.report("lowering a post's trending score", e);
		}
	}

	// Without Redis there is no ranking, so Discover is empty rather than an error.
	public List<Long> topPostIds(int limit) {
		try {
			Set<String> ids = redisTemplate.opsForZSet().reverseRange(TRENDING_KEY, 0, limit - 1L);
			if (ids == null) {
				return List.of();
			}
			return ids.stream().map(Long::valueOf).toList();
		}
		catch (RuntimeException e) {
			RedisFailures.report("reading the trending ranking", e);
			return List.of();
		}
	}

	/**
	 * Replaces the whole ranking with the given like counts (post id to likes). Built under a temporary key and renamed
	 * over the real one, so Discover is never half-filled; a like that lands during the rebuild may be missed until
	 * the next one. Best effort like the rest: when Redis is down it is reported and skipped.
	 */
	public void replaceAll(Map<Long, Long> likesPerPost) {
		try {
			if (likesPerPost.isEmpty()) {
				redisTemplate.delete(TRENDING_KEY);
				return;
			}
			redisTemplate.delete(REBUILD_KEY);
			Set<ZSetOperations.TypedTuple<String>> batch = new HashSet<>();
			for (Map.Entry<Long, Long> entry : likesPerPost.entrySet()) {
				batch.add(ZSetOperations.TypedTuple.of(entry.getKey().toString(), entry.getValue().doubleValue()));
				if (batch.size() >= REBUILD_BATCH) {
					redisTemplate.opsForZSet().add(REBUILD_KEY, batch);
					batch = new HashSet<>();
				}
			}
			if (!batch.isEmpty()) {
				redisTemplate.opsForZSet().add(REBUILD_KEY, batch);
			}
			redisTemplate.rename(REBUILD_KEY, TRENDING_KEY);
		}
		catch (RuntimeException e) {
			RedisFailures.report("rebuilding the trending ranking", e);
		}
	}

}
