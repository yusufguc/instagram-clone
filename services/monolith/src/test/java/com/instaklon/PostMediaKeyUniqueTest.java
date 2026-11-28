package com.instaklon;

import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** V24: one photo, one post. The database refuses a second post with the same media key; posts without a photo are free. */
class PostMediaKeyUniqueTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	PostRepository posts;

	private Post post(AuthResponse author, String mediaKey) {
		return posts.saveAndFlush(Post.builder().userId(author.userId()).caption("uniq").status(PostStatus.PUBLISHED)
				.mediaKey(mediaKey).build());
	}

	@Test
	void aSecondPostWithAnExistingMediaKeyIsRefused() {
		AuthResponse author = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("uniq_author", "uniq_author@example.com", "password123"), AuthResponse.class).getBody();
		String key = "m/uniq-" + UUID.randomUUID();
		post(author, key);

		assertThatThrownBy(() -> post(author, key)).isInstanceOf(DataIntegrityViolationException.class)
				.hasMessageContaining("idx_posts_media_key_unique");
	}

	@Test
	void postsWithoutAPhotoMayBeManyAndDifferentKeysAreFine() {
		AuthResponse author = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("uniq_author2", "uniq_author2@example.com", "password123"), AuthResponse.class).getBody();
		post(author, null);
		post(author, null);
		post(author, "m/uniq-" + UUID.randomUUID());
		assertThat(posts.count()).isGreaterThanOrEqualTo(3);
	}

}
