package com.instaklon.post;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PostRepository extends JpaRepository<Post, Long> {

	List<Post> findByUserIdInAndStatusOrderByCreatedAtDesc(List<Long> userIds, PostStatus status, Pageable pageable);

	List<Post> findByUserIdOrderByCreatedAtDescIdDesc(Long userId, Pageable pageable);

	List<Post> findByUserIdAndStatusOrderByCreatedAtDescIdDesc(Long userId, PostStatus status, Pageable pageable);

	long countByUserId(Long userId);

	long countByUserIdAndStatus(Long userId, PostStatus status);

	List<Post> findByIdInAndStatus(List<Long> ids, PostStatus status);

}
