package com.instaklon.events.identity;

/**
 * The last message of a copy: how many of each kind were sent. identity-service compares them with what is in its tables
 * before it calls the copy done. {@code links} counts {@link IdentityImportedLink} messages.
 */
public record IdentityImportEnd(String runId, long users, long tokens, long links) {
}
