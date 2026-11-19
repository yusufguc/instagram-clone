package com.instaklon.moderationservice.review;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * The same JSON as the monolith's PostResponse, which the admin pages already read (ADR-0012): the frontend does not change.
 * Like, comment and "liked by me" are what a post that was never published has: nothing. The admin pages do not show them.
 */
public record ReviewItemResponse(Long id, Long userId, String authorUsername, String caption, String status,
		long likeCount, boolean likedByMe, long commentCount, @JsonInclude(JsonInclude.Include.NON_NULL) String imageUrl,
		Instant createdAt) {

	static ReviewItemResponse of(ReviewItem item, String imageUrl) {
		return new ReviewItemResponse(item.getPostId(), item.getAuthorId(), item.getAuthorUsername(), item.getCaption(),
				item.getStatus().name(), 0, false, 0, imageUrl, item.getPostCreatedAt());
	}

}
