package com.instaklon.notificationservice.api;

import io.swagger.v3.oas.annotations.media.Schema;

public record UnreadCountResponse(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long count) {
}
