package com.instaklon.events.moderation;

/**
 * Kafka message published by moderation-service once it has scored a post image: the answer to a
 * {@link com.instaklon.events.post.PostUploadedEvent}. {@code score} is the model's unsafe score (0..1) that led to
 * the verdict. The consumer must tolerate the same event twice: a repeated question is answered again.
 */
public record PostModeratedEvent(Long postId, ModerationVerdict verdict, double score) {
}
