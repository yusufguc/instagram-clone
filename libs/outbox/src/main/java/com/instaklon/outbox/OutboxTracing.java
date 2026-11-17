package com.instaklon.outbox;

/**
 * The outbox's only contact with tracing. The relay sends a row later and from another thread, so the trace that was
 * active when the row was written would be lost; this keeps it with the row. Applications without a tracer get
 * {@link #NONE}.
 */
public interface OutboxTracing {

	OutboxTracing NONE = new OutboxTracing() {
		@Override
		public String capture() {
			return null;
		}

		@Override
		public Scope restore(String traceParent) {
			return () -> {
			};
		}
	};

	/** The current trace context as a W3C {@code traceparent} value, or null when there is none. */
	String capture();

	/** Makes the stored context current until the scope is closed. A null or unreadable value changes nothing. */
	Scope restore(String traceParent);

	@FunctionalInterface
	interface Scope extends AutoCloseable {

		@Override
		void close();

	}

}
