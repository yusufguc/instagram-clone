package com.instaklon.events.post;

/**
 * Kafka message published by the monolith when a post is uploaded: the question "is this photo acceptable?".
 *
 * moderation-service cannot read the {@code posts} table, so the event carries what it needs: {@code authorId}
 * (whose post this is) and {@code mediaKey} (which object to download). The last three fields exist only so that the
 * admin review queue, which lives in moderation-service (ADR-0012), can show the post without asking the monolith:
 * the author's username and the caption as they were when the post was sent, and the post's creation time in epoch
 * milliseconds. Every field after {@code postId} is null on messages written before it existed; moderation-service
 * skips a message without {@code mediaKey} and relies on the sweeper to ask again with full fields. The answer is a
 * {@link com.instaklon.events.moderation.PostModeratedEvent}.
 *
 * {@code thumbnailKey} was added for media-service (ADR-0014, step 2), which records who owns each photo and which post
 * uses it: the thumbnail's object key, null on messages written before it existed and for a post without one.
 * media-service reads {@code postId}, {@code authorId}, {@code mediaKey}, {@code thumbnailKey} and {@code createdAtMillis}.
 */
public record PostUploadedEvent(Long postId, Long authorId, String mediaKey, String authorUsername, String caption,
		Long createdAtMillis, String thumbnailKey) {
}
