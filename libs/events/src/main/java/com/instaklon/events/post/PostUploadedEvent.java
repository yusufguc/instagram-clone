package com.instaklon.events.post;

/**
 * Kafka message published when a post is uploaded.
 *
 * The monolith's moderation consumer still reads only {@code postId} and re-reads current state from Postgres
 * rather than trusting a possibly stale payload. {@code authorId} and {@code mediaKey} are here because the
 * future moderation-service cannot read the {@code posts} table: it needs to know whose post this is and which
 * object to download. Both are null on messages written before the fields existed.
 */
public record PostUploadedEvent(Long postId, Long authorId, String mediaKey) {
}
