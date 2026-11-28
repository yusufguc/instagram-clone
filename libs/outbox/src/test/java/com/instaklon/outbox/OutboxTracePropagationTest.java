package com.instaklon.outbox;

import com.instaklon.events.Topics;
import com.instaklon.events.post.PostUploadedEvent;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.handler.DefaultTracingObservationHandler;
import io.micrometer.tracing.handler.PropagatingSenderTracingObservationHandler;
import io.micrometer.tracing.otel.bridge.OtelCurrentTraceContext;
import io.micrometer.tracing.otel.bridge.OtelPropagator;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.Serializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The relay sends a row later, on its own thread, so the trace that was active when the row was written must travel
 * with the row. A real OpenTelemetry tracer and a real Kafka observation are used; only Kafka itself is a mock producer.
 */
class OutboxTracePropagationTest {

	private final OutboxRepository repository = mock(OutboxRepository.class);
	private final List<OutboxEvent> saved = new ArrayList<>();
	private final MockProducer<String, Object> producer = new MockProducer<String, Object>(true, null, new StringSerializer(), (Serializer<Object>) (topic, data) -> new byte[0]);
	private Tracer tracer;
	private OutboxTracing tracing;
	private OutboxPublisher publisher;
	private OutboxRelay relay;

	@SuppressWarnings("unchecked")
	@BeforeEach
	void setUp() {
		SdkTracerProvider provider = SdkTracerProvider.builder().build();
		OpenTelemetrySdk otel = OpenTelemetrySdk.builder().setTracerProvider(provider)
				.setPropagators(ContextPropagators.create(W3CTraceContextPropagator.getInstance())).build();
		io.opentelemetry.api.trace.Tracer otelTracer = otel.getTracer("test");
		OtelCurrentTraceContext current = new OtelCurrentTraceContext();
		tracer = new OtelTracer(otelTracer, current, event -> {
		});
		OtelPropagator propagator = new OtelPropagator(otel.getPropagators(), otelTracer);

		ObservationRegistry observations = ObservationRegistry.create();
		observations.observationConfig().observationHandler(new ObservationHandler.FirstMatchingCompositeObservationHandler(
				new PropagatingSenderTracingObservationHandler<>(tracer, propagator),
				new DefaultTracingObservationHandler(tracer)));

		ProducerFactory<String, Object> factory = mock(ProducerFactory.class);
		when(factory.createProducer()).thenReturn(producer);
		KafkaTemplate<String, Object> kafka = new KafkaTemplate<>(factory);
		kafka.setObservationEnabled(true);
		kafka.setObservationRegistry(observations);

		when(repository.save(any(OutboxEvent.class))).thenAnswer(call -> {
			OutboxEvent event = call.getArgument(0);
			saved.add(event);
			return event;
		});
		PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
		when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		when(repository.lockUnsent(anyInt())).thenAnswer(call -> saved.stream().filter(e -> e.getSentAt() == null).toList());

		tracing = new MicrometerOutboxTracing(tracer);
		publisher = new OutboxPublisher(repository, tracing);
		relay = new OutboxRelay(repository, kafka, transactions, 100, Duration.ofSeconds(5), Duration.ofDays(1), 500,
				Duration.ofHours(1), Duration.ofSeconds(1), tracing);
	}

	private void publishPost(long postId) {
		publisher.publish(Topics.POST_UPLOADED, Long.toString(postId), new PostUploadedEvent(postId, 1L, "k", null, null, null, null));
	}

	private static String traceIdOf(String traceParent) {
		return traceParent.split("-")[1];
	}

	private static String header(org.apache.kafka.clients.producer.ProducerRecord<String, Object> record, String name) {
		Header header = record.headers().lastHeader(name);
		return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
	}

	@Test
	void aRowWrittenInsideATraceKeepsItAndTheSendContinuesThatTrace() {
		Span request = tracer.nextSpan().name("http request").start();
		try (Tracer.SpanInScope ignored = tracer.withSpan(request)) {
			publishPost(1);
		}
		finally {
			request.end();
		}

		assertThat(saved).hasSize(1);
		assertThat(saved.get(0).getTraceParent()).as("stored with the row").isNotNull();
		assertThat(traceIdOf(saved.get(0).getTraceParent())).isEqualTo(request.context().traceId());

		// The relay runs later, outside any trace: only what was stored can connect the send to the request.
		assertThat(tracer.currentSpan()).isNull();
		assertThat(relay.deliverBatch()).isEqualTo(1);

		assertThat(producer.history()).hasSize(1);
		String sent = header(producer.history().get(0), "traceparent");
		assertThat(sent).as("traceparent header on the Kafka record").isNotNull();
		assertThat(traceIdOf(sent)).isEqualTo(request.context().traceId());
	}

	@Test
	void aRowWrittenOutsideAnyTraceHasNoContextAndIsStillSent() {
		publishPost(2);

		assertThat(saved.get(0).getTraceParent()).isNull();
		assertThat(relay.deliverBatch()).isEqualTo(1);
		assertThat(producer.history()).hasSize(1);
		assertThat(saved.get(0).getSentAt()).isNotNull();
	}

	@Test
	void aStoredContextThatCannotBeReadDoesNotStopTheSend() {
		publishPost(3);
		saved.get(0).setTraceParent("garbage");

		assertThat(relay.deliverBatch()).isEqualTo(1);
		assertThat(producer.history()).hasSize(1);
	}

}
