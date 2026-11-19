package com.instaklon.post;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface PostRepository extends JpaRepository<Post, Long> {

	List<Post> findByUserIdInAndStatusAndIdLessThanOrderByIdDesc(List<Long> userIds, PostStatus status, long before,
			Pageable pageable);

	List<Post> findByUserIdAndIdLessThanOrderByIdDesc(Long userId, long before, Pageable pageable);

	List<Post> findByUserIdAndStatusAndIdLessThanOrderByIdDesc(Long userId, PostStatus status, long before,
			Pageable pageable);

	long countByUserId(Long userId);

	long countByUserIdAndStatus(Long userId, PostStatus status);

	List<Post> findByStatusOrderByCreatedAtAscIdAsc(PostStatus status, Pageable pageable);

	List<Post> findByStatusAndIdLessThanOrderByIdDesc(PostStatus status, long before, Pageable pageable);

	long countByStatus(PostStatus status);

	@Query("select min(p.createdAt) from Post p where p.status = :status")
	java.time.Instant oldestCreatedAt(@Param("status") PostStatus status);

	// Moves a post only if it is still in the expected state, so two moderators acting at once cannot both win.
	@Modifying
	@Query("update Post p set p.status = :to where p.id = :id and p.status = :from")
	int transition(@Param("id") Long id, @Param("from") PostStatus from, @Param("to") PostStatus to);

	// Like transition, from any of several states: an admin's decision made while the verdict is still on its way (PENDING).
	@Modifying
	@Query("update Post p set p.status = :to where p.id = :id and p.status in :from")
	int transitionFromAny(@Param("id") Long id, @Param("from") java.util.Collection<PostStatus> from, @Param("to") PostStatus to);

	List<Post> findByIdInAndStatus(List<Long> ids, PostStatus status);

	// Which of these stored files does some post still point to? (The media cleanup keeps those.)
	@Query("select p.mediaKey from Post p where p.mediaKey in :keys")
	List<String> findMediaKeysIn(@Param("keys") java.util.Collection<String> keys);

	@Query("select p.thumbnailKey from Post p where p.thumbnailKey in :keys")
	List<String> findThumbnailKeysIn(@Param("keys") java.util.Collection<String> keys);

	boolean existsByMediaKey(String mediaKey);

	// Posts still waiting for a verdict long after moderation was asked for, that have not used up their retries and
	// whose "post uploaded" event is not simply still waiting in the outbox (Kafka being down is not the model's fault).
	// SKIP LOCKED: a second instance's sweeper takes other rows instead of waiting for, or repeating, these.
	@Query(value = """
			select * from posts p
			where p.status = 'PENDING'
			  and p.moderation_requested_at < :before
			  and p.moderation_attempts < :maxAttempts
			  and not exists (select 1 from outbox_events o
			                  where o.topic = :topic and o.event_key = cast(p.id as varchar)
			                    and o.sent_at is null and o.failed_at is null)
			order by p.id
			limit :batch
			for update of p skip locked
			""", nativeQuery = true)
	List<Post> lockStalePending(@Param("before") java.time.Instant before, @Param("maxAttempts") int maxAttempts,
			@Param("topic") String topic, @Param("batch") int batch);

}
