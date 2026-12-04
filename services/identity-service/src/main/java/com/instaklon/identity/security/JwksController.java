package com.instaklon.identity.security;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Map;

/** The public keys that verify access tokens, for services that must check a token without being able to mint one. */
// Not in the API document: it is not an /api path, the frontend has no call for it, and core-service's own is hidden too.
@Hidden
@RestController
public class JwksController {

	private final JwtKeys keys;

	public JwksController(JwtKeys keys) {
		this.keys = keys;
	}

	@GetMapping("/.well-known/jwks.json")
	public ResponseEntity<Map<String, Object>> jwks() {
		return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePublic()).body(keys.jwks());
	}

}
