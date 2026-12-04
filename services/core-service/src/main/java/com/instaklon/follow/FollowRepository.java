package com.instaklon.follow;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface FollowRepository extends JpaRepository<Follow, Long> {

	Optional<Follow> findByFollowerIdAndFolloweeId(Long followerId, Long followeeId);

	List<Follow> findByFolloweeIdAndStatus(Long followeeId, FollowStatus status);

	List<Follow> findByFollowerIdAndStatus(Long followerId, FollowStatus status);

	long countByFolloweeIdAndStatus(Long followeeId, FollowStatus status);

	long countByFollowerIdAndStatus(Long followerId, FollowStatus status);

	// The pattern is a LIKE pattern built by the service (escaped with '!'); "%" alone matches everyone.
	@Query("select f from Follow f, User u where f.followeeId = :target and f.status = :status and f.id < :before "
			+ "and u.id = f.followerId and lower(u.username) like :pattern escape '!' order by f.id desc")
	List<Follow> findFollowersPage(@Param("target") Long target, @Param("status") FollowStatus status,
			@Param("before") long before, @Param("pattern") String pattern, Pageable pageable);

	@Query("select f from Follow f, User u where f.followerId = :target and f.status = :status and f.id < :before "
			+ "and u.id = f.followeeId and lower(u.username) like :pattern escape '!' order by f.id desc")
	List<Follow> findFollowingPage(@Param("target") Long target, @Param("status") FollowStatus status,
			@Param("before") long before, @Param("pattern") String pattern, Pageable pageable);

}
