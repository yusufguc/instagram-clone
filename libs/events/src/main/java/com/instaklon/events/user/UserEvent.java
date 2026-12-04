package com.instaklon.events.user;

/**
 * The current state of a user (ADR-0013), keyed by user id on a compacted topic: the latest message per user is the
 * truth, so a consumer can rebuild its copy from the topic alone. It is published when a user is created and once for
 * every user that existed before the topic did (core-service migration). It is not a "registered" fact, so a later
 * version can publish a changed username as the same type.
 */
public record UserEvent(Long userId, String username) {
}
