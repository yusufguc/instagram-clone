package com.instaklon.moderationservice;

import com.instaklon.events.moderation.ModerationVerdict;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** What was decided about one post. Written once; the monolith never sees this table. */
@Entity
@Table(name = "moderation_results")
public class ModerationResult {

	@Id
	@Column(name = "post_id")
	private Long postId;

	@Column(name = "author_id")
	private Long authorId;

	@Column(name = "media_key")
	private String mediaKey;

	@Column(nullable = false)
	private double score;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 10)
	private ModerationVerdict verdict;

	@Column(name = "decided_at", nullable = false, insertable = false, updatable = false)
	private Instant decidedAt;

	protected ModerationResult() {
	}

	public Long getPostId() {
		return postId;
	}

	public Long getAuthorId() {
		return authorId;
	}

	public String getMediaKey() {
		return mediaKey;
	}

	public double getScore() {
		return score;
	}

	public ModerationVerdict getVerdict() {
		return verdict;
	}

	public Instant getDecidedAt() {
		return decidedAt;
	}

}
