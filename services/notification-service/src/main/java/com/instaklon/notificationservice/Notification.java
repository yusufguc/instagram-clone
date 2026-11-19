package com.instaklon.notificationservice;

import com.instaklon.events.notification.NotificationType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "notifications")
public class Notification {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "recipient_user_id", nullable = false)
	private Long recipientUserId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private NotificationType type;

	@Column(name = "actor_user_id")
	private Long actorUserId;

	@Column(name = "post_id")
	private Long postId;

	@Column(name = "event_id")
	private UUID eventId;

	@Column(nullable = false)
	private boolean read;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	protected Notification() {
	}

	public Notification(Long recipientUserId, NotificationType type, Long actorUserId, Long postId, UUID eventId) {
		this.recipientUserId = recipientUserId;
		this.type = type;
		this.actorUserId = actorUserId;
		this.postId = postId;
		this.eventId = eventId;
		this.read = false;
		this.createdAt = Instant.now();
	}

	public Long getId() {
		return id;
	}

	public Long getRecipientUserId() {
		return recipientUserId;
	}

	public NotificationType getType() {
		return type;
	}

	public Long getActorUserId() {
		return actorUserId;
	}

	public Long getPostId() {
		return postId;
	}

	public UUID getEventId() {
		return eventId;
	}

	public boolean isRead() {
		return read;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

}
