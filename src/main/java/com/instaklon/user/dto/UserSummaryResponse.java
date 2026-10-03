package com.instaklon.user.dto;

import java.time.Instant;

public record UserSummaryResponse(Long id, String username, boolean privateAccount, Instant createdAt) {
}
