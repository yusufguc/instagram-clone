package com.instaklon.post;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** The creation time is what Postgres will store, so the event built from the entity agrees with the row read back. */
class PostCreatedAtTest {

	@Test
	void createdAtHasNoPrecisionBeyondWhatTheDatabaseKeeps() throws Exception {
		Post post = new Post();
		Method onCreate = Post.class.getDeclaredMethod("onCreate");
		onCreate.setAccessible(true);

		onCreate.invoke(post);

		assertThat(post.getCreatedAt()).isEqualTo(post.getCreatedAt().truncatedTo(ChronoUnit.MICROS));
		assertThat(post.getModerationRequestedAt()).isEqualTo(post.getCreatedAt());
	}

}
