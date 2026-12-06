package com.instaklon.identity.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
		// The name is shown on every page and put into links, so it is kept to characters that need no escaping and
		// cannot be mistaken for each other (no spaces, no markup). The same rule is in the frontend's form.
		@NotBlank
		@Pattern(regexp = "^[A-Za-z0-9._]{3,30}$",
				message = "must be 3 to 30 characters: letters, digits, '.' and '_'")
		String username,
		@NotBlank @Email String email,
		@NotBlank @Size(min = 8) String password
) {
}
