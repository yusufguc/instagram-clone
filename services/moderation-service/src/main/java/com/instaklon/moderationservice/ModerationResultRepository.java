package com.instaklon.moderationservice;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ModerationResultRepository extends JpaRepository<ModerationResult, Long> {

	/**
	 * Stores the result unless the post already has one; returns how many rows were written (0 or 1). Two
	 * deliveries racing on the same post cannot both insert, and the loser does not fail: it is told "0" and
	 * answers with what the winner stored.
	 */
	@Modifying
	@Query(value = """
			INSERT INTO moderation_results (post_id, author_id, media_key, score, verdict)
			VALUES (:postId, :authorId, :mediaKey, :score, :verdict)
			ON CONFLICT (post_id) DO NOTHING
			""", nativeQuery = true)
	int insertIfAbsent(@Param("postId") Long postId, @Param("authorId") Long authorId,
			@Param("mediaKey") String mediaKey, @Param("score") double score, @Param("verdict") String verdict);

}
