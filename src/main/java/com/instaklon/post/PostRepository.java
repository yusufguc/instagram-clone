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

	// Moves a post only if it is still in the expected state, so two moderators acting at once cannot both win.
	@Modifying
	@Query("update Post p set p.status = :to where p.id = :id and p.status = :from")
	int transition(@Param("id") Long id, @Param("from") PostStatus from, @Param("to") PostStatus to);

	List<Post> findByIdInAndStatus(List<Long> ids, PostStatus status);

}
