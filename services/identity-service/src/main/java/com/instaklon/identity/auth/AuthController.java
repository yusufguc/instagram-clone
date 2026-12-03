package com.instaklon.identity.auth;

import com.instaklon.identity.ratelimit.AuthRateLimits;
import com.instaklon.identity.auth.dto.AuthResponse;
import com.instaklon.identity.auth.dto.LoginRequest;
import com.instaklon.identity.auth.dto.RegisterRequest;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import jakarta.servlet.http.HttpServletRequest;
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

// Signing in, registering and refreshing need no bearer token (refresh and logout use the cookie).
@SecurityRequirements
@RestController
@RequestMapping("/api/auth")
public class AuthController {

	private final AuthService authService;
	private final RefreshCookies refreshCookies;
	private final AuthRateLimits limits;

	public AuthController(AuthService authService, RefreshCookies refreshCookies, AuthRateLimits limits) {
		this.limits = limits;
		this.authService = authService;
		this.refreshCookies = refreshCookies;
	}

	@PostMapping("/register")
	public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request, HttpServletRequest http) {
		limits.beforeRegister(http.getRemoteAddr());
		return withRefreshCookie(HttpStatus.CREATED, authService.register(request));
	}

	@PostMapping("/login")
	public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
		String address = http.getRemoteAddr();
		limits.beforeLogin(address, request.email());
		AuthResult result;
		try {
			result = authService.login(request);
		}
		catch (AuthenticationException e) {
			limits.loginFailed(address, request.email());
			throw e;
		}
		limits.loginSucceeded(address, request.email());
		return withRefreshCookie(HttpStatus.OK, result);
	}

	// A failed refresh leaves the cookie alone: a request carrying a stale token
	// (another tab already rotated it) must not wipe the valid cookie that tab
	// just received. A dead cookie is harmless and expires on its own.
	@PostMapping("/refresh")
	public ResponseEntity<AuthResponse> refresh(
			@CookieValue(name = RefreshCookies.NAME, required = false) String refreshToken) {
		if (refreshToken == null) {
			throw new BadCredentialsException("missing refresh token");
		}
		return withRefreshCookie(HttpStatus.OK, authService.refresh(refreshToken));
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
