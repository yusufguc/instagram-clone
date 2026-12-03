package com.instaklon.identity.auth;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {

	// Locks the row, so a second request presenting the same token waits for the first and sees what it did.
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select t from RefreshToken t where t.id = :id")
	Optional<RefreshToken> findByIdForUpdate(@Param("id") Long id);

	// Expired before the cut-off, or rotated before it (a rotated token is only ever retried within the grace
	// period). A token and its successor are both old when the predecessor is, so the self reference never blocks.
	@Modifying
	@Query("delete from RefreshToken t where t.expiresAt < :before or (t.rotatedAt is not null and t.rotatedAt < :before)")
	int deleteStale(@Param("before") java.time.Instant before);

}
