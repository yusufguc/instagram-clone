package com.instaklon.post.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreatePostRequest(
		@NotBlank @Size(max = 2200) String caption
) {
}
