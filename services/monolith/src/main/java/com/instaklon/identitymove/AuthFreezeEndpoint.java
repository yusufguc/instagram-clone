package com.instaklon.identitymove;

import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.annotation.WriteOperation;
import org.springframework.boot.actuate.endpoint.web.WebEndpointResponse;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * The runtime switch of the auth freeze, on the management port only (never on 8082 or through the gateway):
 * {@code GET /actuator/authfreeze} reads it, {@code POST /actuator/authfreeze} with {@code {"frozen": true}} sets it.
 * Not unfrozen while an export is running.
 */
@Component
@Endpoint(id = "authfreeze")
public class AuthFreezeEndpoint {

	private final AuthFreeze freeze;

	public AuthFreezeEndpoint(AuthFreeze freeze) {
		this.freeze = freeze;
	}

	@ReadOperation
	public Map<String, Object> state() {
		return Map.of("frozen", freeze.isFrozen());
	}

	@WriteOperation
	public WebEndpointResponse<Map<String, Object>> set(Boolean frozen) {
		if (frozen == null) {
			return new WebEndpointResponse<>(Map.of("error", "frozen (true or false) is required"), 400);
		}
		if (frozen) {
			freeze.freeze();
		}
		else if (!freeze.unfreeze()) {
			return new WebEndpointResponse<>(Map.of("error", "an export is running; unfreezing now would let tokens rotate mid-copy",
					"frozen", freeze.isFrozen()), 409);
		}
		return new WebEndpointResponse<>(Map.of("frozen", freeze.isFrozen()), 200);
	}

}
