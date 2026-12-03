package com.instaklon.gateway;

import com.nimbusds.jose.jwk.RSAKey;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * A gateway in front of a stub monolith (UPSTREAM) that publishes its keys on a stub JWKS endpoint, with a real Redis
 * for the request limiter. Everything stubbed here is outside the gateway; what is tested is the gateway's own behaviour.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
		"management.server.port=0",
		"management.tracing.export.otlp.enabled=false"
})
@AutoConfigureWebTestClient
abstract class GatewayTestBase {

	static final String FRONTEND_ORIGIN = "http://localhost:5173";

	static final RSAKey KEY = Tokens.newKey();
	static final UpstreamStub UPSTREAM = new UpstreamStub();
	static final UpstreamStub MODERATION = new UpstreamStub("moderation");
	static final UpstreamStub NOTIFICATION = new UpstreamStub("notification");
	static final UpstreamStub MEDIA = new UpstreamStub("media");
	static final UpstreamStub IDENTITY = new UpstreamStub("identity");
	static final JwksStub JWKS = new JwksStub(KEY);

	@DynamicPropertySource
	static void stubs(DynamicPropertyRegistry registry) {
		registry.add("GATEWAY_MONOLITH_URI", UPSTREAM::uri);
		registry.add("GATEWAY_MODERATION_URI", MODERATION::uri);
		registry.add("GATEWAY_NOTIFICATION_URI", NOTIFICATION::uri);
		registry.add("GATEWAY_MEDIA_URI", MEDIA::uri);
		registry.add("GATEWAY_IDENTITY_URI", IDENTITY::uri);
	}

	// Not in stubs(): a property a subclass registers does not override one registered here.
	static void sharedRedis(DynamicPropertyRegistry registry) {
		registry.add("spring.data.redis.host", SharedRedis::host);
		registry.add("spring.data.redis.port", SharedRedis::port);
	}

	static void sharedJwks(DynamicPropertyRegistry registry) {
		registry.add("GATEWAY_JWKS_URI", JWKS::uri);
	}

	@Autowired
	WebTestClient client;

	@BeforeEach
	void forgetRequests() {
		UPSTREAM.forget();
		MODERATION.forget();
		NOTIFICATION.forget();
		MEDIA.forget();
		IDENTITY.forget();
	}

	static String bearer(String token) {
		return "Bearer " + token;
	}

}
