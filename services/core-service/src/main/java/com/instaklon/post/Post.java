package com.instaklon.post;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "posts")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Post {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "user_id", nullable = false)
	private Long userId;

	@Column(nullable = false, length = 2200)
	private String caption;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private PostStatus status;

	@Column(name = "media_key")
	private String mediaKey;

	@Column(name = "thumbnail_key")
	private String thumbnailKey;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	// When moderation was last asked for, and how many times the sweeper asked again after the first.
	@Column(name = "moderation_requested_at", nullable = false)
	private Instant moderationRequestedAt;

	@Column(name = "moderation_attempts", nullable = false)
	private int moderationAttempts;

	@PrePersist
	void onCreate() {
		if (createdAt == null) {
			// Postgres keeps microseconds and rounds the rest. Cut here, the value in memory (which goes into the
			// post-uploaded event, in milliseconds) is the one the row will hold, instead of one millisecond off now and then.
			createdAt = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
		}
		if (moderationRequestedAt == null) {
			moderationRequestedAt = createdAt;
		}
		if (status == null) {
			status = PostStatus.PENDING;
		}
	}

}
