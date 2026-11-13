package com.instaklon;

import com.instaklon.engagement.Like;
import com.instaklon.engagement.LikeRepository;
import com.instaklon.engagement.TrendingReconciler;
import com.instaklon.engagement.TrendingService;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The Discover ranking lives in Redis and is only a copy of the likes table. After Redis loses its data, or after
 * likes were made while it was down, the copy is wrong; the reconciler rebuilds it from the likes themselves.
 */
class TrendingReconcilerIntegrationTest extends IntegrationTestBase {

	private static final String KEY = "trending:posts";

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	PostRepository postRepository;

	@Autowired
	LikeRepository likeRepository;

	@Autowired
	StringRedisTemplate redis;

	@Autowired
	TrendingReconciler reconciler;

	@Autowired
	TrendingService trending;

	private long user(String name) {
		return restTemplate.postForEntity("/api/auth/register", new RegisterRequest(name, name + "@example.com", "password123"),
				AuthResponse.class).getBody().userId();
	}

	private long postBy(long author) {
		return postRepository.save(Post.builder().userId(author).caption("trending").status(PostStatus.PUBLISHED).build()).getId();
	}

	private void like(long post, long... users) {
		for (long u : users) {
			likeRepository.save(Like.builder().postId(post).userId(u).build());
		}
	}

	private Double score(long post) {
		return redis.opsForZSet().score(KEY, Long.toString(post));
	}

	@Test
	void theRankingIsRebuiltFromTheLikesWhenRedisHasLostIt() {
		long author = user("tr_author");
		long a = user("tr_a"), b = user("tr_b"), c = user("tr_c");
		long popular = postBy(author), liked = postBy(author), ignored = postBy(author);
		like(popular, a, b, c);
		like(liked, a);

		assertThat(score(popular)).as("Redis starts empty").isNull();
		reconciler.reconcile();

		assertThat(score(popular)).isEqualTo(3.0);
		assertThat(score(liked)).isEqualTo(1.0);
		assertThat(score(ignored)).as("no likes, not trending").isNull();
	}

	@Test
	void wrongScoresAreCorrectedAndPostsWithoutLikesAreDropped() {
		long author = user("tr_author2");
		long a = user("tr_a2"), b = user("tr_b2");
		long post = postBy(author), unliked = postBy(author);
		like(post, a, b);
		redis.opsForZSet().add(KEY, Long.toString(post), 99);
		redis.opsForZSet().add(KEY, Long.toString(unliked), 7); // its likes were taken back while Redis was away

		reconciler.reconcile();

		assertThat(score(post)).isEqualTo(2.0);
		assertThat(score(unliked)).isNull();
	}

	@Test
	void replacingTheRankingWithNothingEmptiesIt() {
		redis.opsForZSet().add(KEY, "123456", 4);

		trending.replaceAll(Map.of());

		assertThat(redis.hasKey(KEY)).isFalse();
	}

}
