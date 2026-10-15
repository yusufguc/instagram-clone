package com.instaklon.notification;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

	List<Notification> findByRecipientUserIdAndIdLessThanOrderByIdDesc(Long recipientUserId, long before, Pageable pageable);

	long countByRecipientUserIdAndReadFalse(Long recipientUserId);

	@Modifying
	@Query("update Notification n set n.read = true where n.recipientUserId = :userId and n.read = false")
	void markAllRead(@Param("userId") Long userId);

}
