package com.instaklon.follow.dto;

import io.swagger.v3.oas.annotations.media.Schema;

public record PendingCountResponse(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long count) {
}
