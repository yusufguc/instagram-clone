package com.instaklon.events.moderation;

/**
 * Written by core-service migration (ADR-0012) for each post that was FLAGGED or REJECTED before the review queue moved
 * to moderation-service, so that those posts appear in the new queue. {@code verdict} is the post's status at that
 * moment (FLAGGED or REJECTED). moderation-service ignores the event for a post it already has a review item for.
 */
public record ReviewItemSeededEvent(Long postId, Long authorId, String authorUsername, String caption, String mediaKey,
		Long createdAtMillis, ModerationVerdict verdict) {
}
