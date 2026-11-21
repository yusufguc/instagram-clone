package com.instaklon.moderationservice.review;

import io.swagger.v3.oas.annotations.media.Schema;

public record FlaggedCountResponse(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long count) {
}
