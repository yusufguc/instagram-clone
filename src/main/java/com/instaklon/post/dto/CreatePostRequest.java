package com.instaklon.post.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreatePostRequest(
		@NotNull Long userId,
		@NotBlank @Size(max = 2200) String caption
) {
}
