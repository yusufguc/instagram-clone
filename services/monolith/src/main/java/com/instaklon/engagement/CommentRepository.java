package com.instaklon.engagement;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface CommentRepository extends JpaRepository<Comment, Long> {

	List<Comment> findByPostIdAndIdLessThanOrderByIdDesc(Long postId, long before, Pageable pageable);

	@Query("select c.postId as postId, count(c) as total from Comment c "
			+ "where c.postId in :postIds group by c.postId")
	List<PostCount> countByPostIds(@Param("postIds") Collection<Long> postIds);

}
