package com.instaklon.engagement.dto;

import java.time.Instant;

public record CommentResponse(Long id, Long postId, Long userId, String body, Instant createdAt) {
}
