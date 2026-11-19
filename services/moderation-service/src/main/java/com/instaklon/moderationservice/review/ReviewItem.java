package com.instaklon.moderationservice.review;

import com.instaklon.events.moderation.ModerationVerdict;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** A post waiting for, or having had, an admin's review. Written by the repository's queries; read through here. */
@Entity
@Table(name = "review_items")
public class ReviewItem {

	/** What the review thinks the post's status is. */
	public enum Status {
		FLAGGED, REJECTED, PUBLISHED
	}

	@Id
	@Column(name = "post_id")
	private Long postId;

	@Column(name = "author_id", nullable = false)
	private Long authorId;

	@Column(name = "author_username", nullable = false)
	private String authorUsername;

	@Column(nullable = false)
	private String caption;

	@Column(name = "media_key")
	private String mediaKey;

	@Column(name = "post_created_at", nullable = false)
	private Instant postCreatedAt;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 10)
	private ModerationVerdict verdict;

	private Double score;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 10)
	private Status status;

	protected ReviewItem() {
	}

	public Long getPostId() {
		return postId;
	}

	public Long getAuthorId() {
		return authorId;
	}

	public String getAuthorUsername() {
		return authorUsername;
	}

	public String getCaption() {
		return caption;
	}

	public String getMediaKey() {
		return mediaKey;
	}

	public Instant getPostCreatedAt() {
		return postCreatedAt;
	}

	public ModerationVerdict getVerdict() {
		return verdict;
	}

	public Double getScore() {
		return score;
	}

	public Status getStatus() {
		return status;
	}

}
