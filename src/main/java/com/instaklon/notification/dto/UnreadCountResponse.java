package com.instaklon.notification.dto;

import io.swagger.v3.oas.annotations.media.Schema;

public record UnreadCountResponse(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long count) {
}
