package com.instaklon.engagement;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface LikeRepository extends JpaRepository<Like, Long> {

	Optional<Like> findByPostIdAndUserId(Long postId, Long userId);

	long countByPostId(Long postId);

	// Fully qualified: "Like" is also a JPQL keyword. Returns how many likes it removed (0 or 1).
	@Modifying
	@Query("delete from com.instaklon.engagement.Like l where l.postId = :postId and l.userId = :userId")
	int deleteByPostIdAndUserId(@Param("postId") Long postId, @Param("userId") Long userId);

	// Fully qualified: "Like" is also a JPQL keyword.
	@Query("select l.postId as postId, count(l) as total from com.instaklon.engagement.Like l "
			+ "where l.postId in :postIds group by l.postId")
	List<PostCount> countByPostIds(@Param("postIds") Collection<Long> postIds);

	// Every post that has likes, with how many: the truth the Redis ranking is a copy of.
	@Query("select l.postId as postId, count(l) as total from com.instaklon.engagement.Like l group by l.postId")
	List<PostCount> countAllByPost();

	@Query("select l.postId from com.instaklon.engagement.Like l "
			+ "where l.userId = :userId and l.postId in :postIds")
	List<Long> findLikedPostIds(@Param("userId") Long userId, @Param("postIds") Collection<Long> postIds);

}
