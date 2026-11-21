package com.instaklon.moderationservice.review;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/**
 * The same JSON as the monolith's PostResponse, which the admin pages already read (ADR-0012): the frontend does not change.
 * Like, comment and "liked by me" are what a post that was never published has: nothing. The admin pages do not show them.
 *
 * In the API document this is published under the monolith's name, PostResponse, with the monolith's fields, enum and
 * required list, so that the two documents the frontend's types are generated from (joined) describe one schema, not two;
 * the join accepts a component that is identical in both and stops on one that differs. thumbnailUrl is part of that
 * schema but is never sent here (null, so left out of the JSON).
 */
@Schema(name = "PostResponse")
public record ReviewItemResponse(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long id,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long userId,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String authorUsername,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String caption,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = { "PENDING", "PUBLISHED", "FLAGGED", "REJECTED" }) String status,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long likeCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean likedByMe,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long commentCount,
		@JsonInclude(JsonInclude.Include.NON_NULL) String imageUrl,
		@JsonInclude(JsonInclude.Include.NON_NULL) String thumbnailUrl,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt) {

	static ReviewItemResponse of(ReviewItem item, String imageUrl) {
		return new ReviewItemResponse(item.getPostId(), item.getAuthorId(), item.getAuthorUsername(), item.getCaption(),
				item.getStatus().name(), 0, false, 0, imageUrl, null, item.getPostCreatedAt());
	}

}
