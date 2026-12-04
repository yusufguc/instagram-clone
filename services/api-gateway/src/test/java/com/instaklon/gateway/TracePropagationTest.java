package com.instaklon.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** A trace starts at the gateway and continues into core-service (ADR-0008): core-service is handed a traceparent. */
class TracePropagationTest extends GatewayTestBase {

	private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";

	@DynamicPropertySource
	static void deps(DynamicPropertyRegistry registry) {
		sharedJwks(registry);
		sharedRedis(registry);
	}

	@Test
	void aRequestThatBroughtNoTraceStartsOneAndTheCoreServiceIsToldItsId() {
		client.get().uri("/api/feed").header(HttpHeaders.AUTHORIZATION, bearer(Tokens.valid(KEY, "9"))).exchange().expectStatus().isOk();

		String traceparent = UPSTREAM.seen().get(0).headers().getFirst("traceparent");
		assertThat(traceparent).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-0[01]");
	}

	@Test
	void aTraceTheCallerStartedIsContinuedNotReplaced() {
		client.get().uri("/api/feed").header(HttpHeaders.AUTHORIZATION, bearer(Tokens.valid(KEY, "9")))
				.header("traceparent", "00-" + TRACE_ID + "-00f067aa0ba902b7-01").exchange().expectStatus().isOk();

		assertThat(UPSTREAM.seen().get(0).headers().getFirst("traceparent")).startsWith("00-" + TRACE_ID + "-");
	}

}
