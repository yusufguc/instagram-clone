package com.instaklon.notification;

import com.instaklon.events.notification.NotificationType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

	List<Notification> findByRecipientUserIdAndIdLessThanOrderByIdDesc(Long recipientUserId, long before, Pageable pageable);

	boolean existsByEventId(UUID eventId);

	boolean existsByTypeAndRecipientUserIdAndActorUserIdAndPostId(NotificationType type, Long recipientUserId,
			Long actorUserId, Long postId);

	long countByRecipientUserIdAndReadFalse(Long recipientUserId);

	@Modifying
	@Query("update Notification n set n.read = true where n.recipientUserId = :userId and n.read = false")
	void markAllRead(@Param("userId") Long userId);

}
