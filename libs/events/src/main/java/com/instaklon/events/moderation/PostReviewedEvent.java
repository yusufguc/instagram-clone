package com.instaklon.events.moderation;

/**
 * Kafka message published by moderation-service when an admin decides about a post. The monolith, which owns
 * {@code posts.status}, applies it and notifies the author (ADR-0012). Redelivery must be harmless: the monolith
 * applies a decision only to a post that is still in the state the decision starts from.
 */
public record PostReviewedEvent(Long postId, ReviewDecision decision, Long adminId, Long decidedAtMillis) {
}
