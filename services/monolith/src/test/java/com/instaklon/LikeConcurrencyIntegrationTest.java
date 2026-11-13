package com.instaklon;

import com.instaklon.engagement.LikeRepository;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Two requests of the same user for the same post can arrive together (a double click, a retry, a load test). The
 * check "already liked?" and the insert are two steps, so both can pass the check; the unique constraint then
 * refuses the second, which must be answered as the conflict it is, not as a server error. Taking a like back has the
 * same shape. Exactly one request wins, the rest are told so, and the ranking agrees with the likes table.
 */
class LikeConcurrencyIntegrationTest extends IntegrationTestBase {

	private static final int THREADS = 12;
	private static final int ROUNDS = 8;

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	PostRepository postRepository;

	@Autowired
	LikeRepository likeRepository;

	@Autowired
	StringRedisTemplate redis;

	private AuthResponse register(String name) {
		return restTemplate.postForEntity("/api/auth/register", new RegisterRequest(name, name + "@example.com", "password123"),
				AuthResponse.class).getBody();
	}

	/** Sends the same request from many threads at the same moment and returns every status. */
	private List<Integer> together(HttpMethod method, String path, AuthResponse who) throws Exception {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(who.accessToken());
		ExecutorService pool = Executors.newFixedThreadPool(THREADS);
		try {
			CountDownLatch go = new CountDownLatch(1);
			List<Future<Integer>> results = new ArrayList<>();
			for (int i = 0; i < THREADS; i++) {
				Callable<Integer> request = () -> {
					go.await();
					return restTemplate.exchange(path, method, new HttpEntity<>(headers), String.class).getStatusCode().value();
				};
				results.add(pool.submit(request));
			}
			go.countDown();
			List<Integer> statuses = new ArrayList<>();
			for (Future<Integer> f : results) {
				statuses.add(f.get());
			}
			return statuses;
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void concurrentLikesAndUnlikesNeverAnswerWithAServerError() throws Exception {
		AuthResponse author = register("lc_author");
		AuthResponse fan = register("lc_fan");
		Long post = postRepository.save(Post.builder().userId(author.userId()).caption("race").status(PostStatus.PUBLISHED).build()).getId();
		String path = "/api/posts/" + post + "/like";

		for (int round = 1; round <= ROUNDS; round++) {
			List<Integer> likes = together(HttpMethod.POST, path, fan);
			assertThat(likes).as("round %d, likes", round).doesNotContain(500)
					.containsOnly(200, 409).filteredOn(s -> s == 200).hasSize(1);
			assertThat(likeRepository.countByPostId(post)).as("round %d, one like stored", round).isEqualTo(1);
			assertThat(redis.opsForZSet().score("trending:posts", post.toString())).as("round %d, ranking after the like", round).isEqualTo(1.0);

			List<Integer> unlikes = together(HttpMethod.DELETE, path, fan);
			assertThat(unlikes).as("round %d, unlikes", round).doesNotContain(500)
					.containsOnly(200, 404).filteredOn(s -> s == 200).hasSize(1);
			assertThat(likeRepository.countByPostId(post)).as("round %d, no like left", round).isZero();
			assertThat(redis.opsForZSet().score("trending:posts", post.toString())).as("round %d, ranking after the unlike", round).isNull();
		}
	}

}
