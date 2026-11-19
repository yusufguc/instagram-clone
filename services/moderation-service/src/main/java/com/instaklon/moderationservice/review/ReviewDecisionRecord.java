package com.instaklon.moderationservice.review;

import com.instaklon.events.moderation.ReviewDecision;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** Who decided what about a post. Append only. */
@Entity
@Table(name = "review_decisions")
public class ReviewDecisionRecord {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "post_id", nullable = false)
	private Long postId;

	@Column(name = "admin_user_id", nullable = false)
	private Long adminUserId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 10)
	private ReviewDecision decision;

	@Column(name = "created_at", nullable = false, insertable = false, updatable = false)
	private Instant createdAt;

	protected ReviewDecisionRecord() {
	}

	public ReviewDecisionRecord(Long postId, Long adminUserId, ReviewDecision decision) {
		this.postId = postId;
		this.adminUserId = adminUserId;
		this.decision = decision;
	}

	public Long getPostId() {
		return postId;
	}

	public Long getAdminUserId() {
		return adminUserId;
	}

	public ReviewDecision getDecision() {
		return decision;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

}
