package com.instaklon.events.media;

/**
 * One photo the monolith had already stored, copied to media-service once (ADR-0014, step 2): which object, who
 * uploaded it and which post uses it. {@code mediaKey} is the identity: it is unique and never changes, so copying the
 * same photo twice names it the same way and needs no event id. {@code thumbnailKey} is null for a post without a
 * thumbnail. Time is epoch milliseconds, as in the other events, because the outbox's JSON writer cannot write an
 * {@code Instant}.
 */
public record MediaImportedEvent(String mediaKey, String thumbnailKey, Long ownerUserId, Long postId, Long createdAtMillis) {
}
