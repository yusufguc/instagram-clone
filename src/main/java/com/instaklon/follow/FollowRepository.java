package com.instaklon.follow;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface FollowRepository extends JpaRepository<Follow, Long> {

	Optional<Follow> findByFollowerIdAndFolloweeId(Long followerId, Long followeeId);

	List<Follow> findByFolloweeIdAndStatus(Long followeeId, FollowStatus status);

	List<Follow> findByFollowerIdAndStatus(Long followerId, FollowStatus status);

	long countByFolloweeIdAndStatus(Long followeeId, FollowStatus status);

	long countByFollowerIdAndStatus(Long followerId, FollowStatus status);

}
