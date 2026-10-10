package com.instaklon.user;

import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.LoginRequest;
import com.instaklon.user.dto.RegisterRequest;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

	private final AuthService authService;
	private final RefreshCookies refreshCookies;

	public AuthController(AuthService authService, RefreshCookies refreshCookies) {
		this.authService = authService;
		this.refreshCookies = refreshCookies;
	}

	@PostMapping("/register")
	public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request) {
		return withRefreshCookie(HttpStatus.CREATED, authService.register(request));
	}

	@PostMapping("/login")
	public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request) {
		return withRefreshCookie(HttpStatus.OK, authService.login(request));
	}

	// The return type is ResponseEntity<?> (a failed refresh must also clear the
	// cookie), so the success body is declared for OpenAPI explicitly.
	@PostMapping("/refresh")
	@ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = AuthResponse.class)))
	public ResponseEntity<?> refresh(@CookieValue(name = RefreshCookies.NAME, required = false) String refreshToken) {
		try {
			if (refreshToken == null) {
				throw new BadCredentialsException("missing refresh token");
			}
			return withRefreshCookie(HttpStatus.OK, authService.refresh(refreshToken));
		}
		catch (AuthenticationException ex) {
			// Drop the dead cookie so the browser stops sending it.
			return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
					.header(HttpHeaders.SET_COOKIE, refreshCookies.clear().toString())
					.body(Map.of("error", "invalid credentials"));
		}
	}

	@PostMapping("/logout")
	public ResponseEntity<Void> logout(@CookieValue(name = RefreshCookies.NAME, required = false) String refreshToken) {
		if (refreshToken != null) {
			authService.logout(refreshToken);
		}
		return ResponseEntity.noContent()
				.header(HttpHeaders.SET_COOKIE, refreshCookies.clear().toString())
				.build();
	}

	private ResponseEntity<AuthResponse> withRefreshCookie(HttpStatus status, AuthResult result) {
		return ResponseEntity.status(status)
				.header(HttpHeaders.SET_COOKIE, refreshCookies.issue(result.refreshToken()).toString())
				.body(new AuthResponse(result.accessToken(), result.userId(), result.username()));
	}

}
