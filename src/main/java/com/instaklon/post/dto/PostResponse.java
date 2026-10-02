package com.instaklon.post.dto;

import com.instaklon.post.PostStatus;

import java.time.Instant;

public record PostResponse(Long id, Long userId, String caption, PostStatus status, Instant createdAt) {
}
