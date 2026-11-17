package com.instaklon.outbox;

import io.micrometer.tracing.CurrentTraceContext;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Keeps the trace context as a W3C {@code traceparent} string, the same format Kafka headers carry, so it needs no
 * tracer-specific storage and any Micrometer Tracing bridge works.
 */
public class MicrometerOutboxTracing implements OutboxTracing {

	private static final Pattern TRACEPARENT = Pattern.compile("00-([0-9a-f]{32})-([0-9a-f]{16})-([0-9a-f]{2})");

	private final Tracer tracer;

	public MicrometerOutboxTracing(Tracer tracer) {
		this.tracer = tracer;
	}

	@Override
	public String capture() {
		TraceContext context = tracer.currentTraceContext().context();
		if (context == null) {
			return null;
		}
		return "00-" + context.traceId() + "-" + context.spanId() + "-" + (Boolean.TRUE.equals(context.sampled()) ? "01" : "00");
	}

	@Override
	public Scope restore(String traceParent) {
		Matcher match = traceParent == null ? null : TRACEPARENT.matcher(traceParent);
		if (match == null || !match.matches()) {
			return () -> {
			};
		}
		// The stored span is only a parent: it ended long ago in the request that wrote the row.
		TraceContext context = tracer.traceContextBuilder().traceId(match.group(1)).spanId(match.group(2))
				.sampled((Integer.parseInt(match.group(3), 16) & 1) == 1).build();
		CurrentTraceContext.Scope scope = tracer.currentTraceContext().newScope(context);
		return scope::close;
	}

}
