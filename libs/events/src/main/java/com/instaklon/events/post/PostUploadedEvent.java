package com.instaklon.events.post;

/**
 * Kafka message published by the monolith when a post is uploaded: the question "is this photo acceptable?".
 *
 * moderation-service cannot read the {@code posts} table, so the event carries what it needs: {@code authorId}
 * (whose post this is) and {@code mediaKey} (which object to download). Both are null on messages written before
 * the fields existed; moderation-service skips those and relies on the sweeper to ask again with full fields. The
 * answer is a {@link com.instaklon.events.moderation.PostModeratedEvent}.
 */
public record PostUploadedEvent(Long postId, Long authorId, String mediaKey) {
}
