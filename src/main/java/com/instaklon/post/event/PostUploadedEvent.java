package com.instaklon.post.event;

/**
 * Kafka message published when a post is uploaded. Carries only the id —
 * the moderation consumer re-reads current state from Postgres rather than
 * trusting a possibly-stale payload.
 */
public record PostUploadedEvent(Long postId) {
}
