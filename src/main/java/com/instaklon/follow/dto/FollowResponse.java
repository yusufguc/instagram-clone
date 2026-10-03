package com.instaklon.follow.dto;

import com.instaklon.follow.FollowStatus;

public record FollowResponse(Long id, Long followerId, Long followeeId, FollowStatus status) {
}
