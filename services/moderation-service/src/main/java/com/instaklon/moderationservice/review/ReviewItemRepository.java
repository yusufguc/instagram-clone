package com.instaklon.moderationservice.review;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface ReviewItemRepository extends JpaRepository<ReviewItem, Long> {

	// Oldest first: the queue is worked in the order posts arrived.
	List<ReviewItem> findByStatusOrderByPostCreatedAtAscPostIdAsc(ReviewItem.Status status, Pageable pageable);

	// Newest first, by post id (ids grow with time), so a cursor neither repeats nor skips items.
	List<ReviewItem> findByStatusAndPostIdLessThanOrderByPostIdDesc(ReviewItem.Status status, long before, Pageable pageable);

	long countByStatus(ReviewItem.Status status);

	/**
	 * Moves an item only if it is still in the expected state, so two admins acting at once cannot both win, and a
	 * decision cannot be taken twice. Returns the rows changed (0 or 1).
	 */
	@Modifying
	@Query("update ReviewItem i set i.status = :to where i.postId = :id and i.status = :from")
	int transition(@Param("id") Long id, @Param("from") ReviewItem.Status from, @Param("to") ReviewItem.Status to);

	/** Adds an item unless the post already has one (a repeated question, a seed after a real score); returns 0 or 1. */
	@Modifying
	@Query(value = """
			INSERT INTO review_items (post_id, author_id, author_username, caption, media_key, post_created_at, verdict, score, status)
			VALUES (:postId, :authorId, :username, :caption, CAST(:mediaKey AS text), :postCreatedAt, :verdict, CAST(:score AS double precision), :verdict)
			ON CONFLICT (post_id) DO NOTHING
			""", nativeQuery = true)
	int insertIfAbsent(@Param("postId") Long postId, @Param("authorId") Long authorId, @Param("username") String username,
			@Param("caption") String caption, @Param("mediaKey") String mediaKey,
			@Param("postCreatedAt") Instant postCreatedAt, @Param("verdict") String verdict, @Param("score") Double score);

}
