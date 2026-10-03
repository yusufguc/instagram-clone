package com.instaklon.follow.dto;

import java.time.Instant;

public record FollowRequestResponse(Long id, Long followerId, String followerUsername, Instant createdAt) {
}
