package com.instaklon.mediaservice.api;

import io.swagger.v3.oas.annotations.media.Schema;

/** What the browser gets after an upload: the key to create the post with, and the thumbnail's key. */
public record UploadResponse(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String mediaKey,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String thumbnailKey) {
}
