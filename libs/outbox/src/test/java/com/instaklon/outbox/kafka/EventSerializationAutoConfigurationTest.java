package com.instaklon.outbox.kafka;

import com.instaklon.events.EventTypes;
import com.instaklon.events.notification.NotificationEvent;
import com.instaklon.events.notification.NotificationType;
import com.instaklon.events.post.PostUploadedEvent;
import org.apache.kafka.common.header.Headers;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.kafka.autoconfigure.DefaultKafkaConsumerFactoryCustomizer;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.serializer.ErrorHandlingDeserializer;
import org.springframework.kafka.support.serializer.DeserializationException;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.util.backoff.BackOffExecution;
import java.util.ArrayList;
import java.util.List;
import static org.mockito.Mockito.mock;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.kafka.support.serializer.JsonSerializer;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EventSerializationAutoConfigurationTest {

	private static String typeHeader(Headers headers) {
		return new String(headers.lastHeader("__TypeId__").value(), StandardCharsets.UTF_8);
	}

	// The consumer factory configures every deserializer it creates; do the same.
	private static JsonDeserializer<Object> configured(JsonDeserializer<Object> deserializer) {
		deserializer.configure(Map.of(), false);
		return deserializer;
	}

	@Test
	void everyRegisteredTypeIsWrittenWithItsLogicalNameAndReadBack() {
		Object[] events = { new PostUploadedEvent(1L, 2L, "m/1", null, null, null, null),
				new NotificationEvent(NotificationType.FOLLOW, 1L, 2L, null, UUID.randomUUID()) };
		try (JsonSerializer<Object> serializer = EventSerializationAutoConfiguration.eventSerializer();
				JsonDeserializer<Object> deserializer = configured(EventSerializationAutoConfiguration.eventDeserializer())) {
			for (Object event : events) {
				Headers headers = new RecordHeaders();
				byte[] bytes = serializer.serialize("t", headers, event);

				assertThat(typeHeader(headers)).isEqualTo(EventTypes.nameOf(event.getClass()));
				assertThat(deserializer.deserialize("t", headers, bytes)).isEqualTo(event);
			}
		}
	}

	@Test
	void everyLegacyClassNameHeaderIsStillReadAsTheNewClass() {
		try (JsonDeserializer<Object> deserializer = configured(EventSerializationAutoConfiguration.eventDeserializer())) {
			for (EventTypes.Entry entry : EventTypes.entries()) {
				if (entry.legacyClassName() == null) {
					continue; // never travelled under a class name
				}
				Headers headers = new RecordHeaders().add("__TypeId__", entry.legacyClassName().getBytes(StandardCharsets.UTF_8));
				byte[] json = (entry.type() == PostUploadedEvent.class ? "{\"postId\":4}"
						: "{\"type\":\"LIKE\",\"recipientUserId\":1,\"actorUserId\":2,\"postId\":3}").getBytes(StandardCharsets.UTF_8);

				assertThat(deserializer.deserialize("t", headers, json)).isInstanceOf(entry.type());
			}
		}
	}

	@Test
	void aHeaderNamingAnyOtherClassIsNotTrusted() {
		try (JsonDeserializer<Object> deserializer = configured(EventSerializationAutoConfiguration.eventDeserializer())) {
			Headers headers = new RecordHeaders().add("__TypeId__", "java.lang.ProcessBuilder".getBytes(StandardCharsets.UTF_8));

			assertThatThrownBy(() -> deserializer.deserialize("t", headers, "{}".getBytes(StandardCharsets.UTF_8)))
					.isInstanceOf(RuntimeException.class);
		}
	}

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(EventSerializationAutoConfiguration.class))
			.withInitializer(context -> context.getBeanFactory()
					.setConversionService(org.springframework.boot.convert.ApplicationConversionService.getSharedInstance()))
			.withBean(KafkaTemplate.class, () -> {
				KafkaTemplate<?, ?> template = mock(KafkaTemplate.class);
				org.mockito.Mockito.doReturn(new DefaultKafkaProducerFactory<>(java.util.Map.<String, Object>of("bootstrap.servers", "localhost:1")))
						.when(template).getProducerFactory();
				return template;
			});

	@Test
	void isRegisteredForAutoConfiguration() {
		List<String> registered = new ArrayList<>();
		ImportCandidates.load(AutoConfiguration.class, getClass().getClassLoader()).forEach(registered::add);
		assertThat(registered).contains(EventSerializationAutoConfiguration.class.getName());
	}

	@Test
	void theConsumerReadsThroughAnErrorHandlingDeserializer() {
		runner.run(context -> {
			DefaultKafkaConsumerFactory<Object, Object> factory = new DefaultKafkaConsumerFactory<>(
					java.util.Map.<String, Object>of("bootstrap.servers", "localhost:1", "group.id", "g",
							"key.deserializer", StringDeserializer.class));
			context.getBean(DefaultKafkaConsumerFactoryCustomizer.class).customize(factory);
			try (var deserializer = factory.getValueDeserializer()) {
				assertThat(deserializer).isInstanceOf(ErrorHandlingDeserializer.class);
			}
		});
	}

	@Test
	void anUnreadableValueBecomesAFailureValueNotAnException() {
		try (ErrorHandlingDeserializer<Object> deserializer = new ErrorHandlingDeserializer<>(
				EventSerializationAutoConfiguration.eventDeserializer())) {
			deserializer.configure(Map.of(), false);
			Headers headers = new RecordHeaders().add("__TypeId__", "nope".getBytes(StandardCharsets.UTF_8));

			assertThat(deserializer.deserialize("t", headers, "x".getBytes(StandardCharsets.UTF_8))).isNull();
			assertThat(headers.lastHeader("springDeserializerExceptionValue")).isNotNull();
			assertThat(DeserializationException.class).isNotNull();
		}
	}

	@Test
	void providesTheDefaultErrorHandler() {
		runner.run(context -> assertThat(context).hasSingleBean(DefaultErrorHandler.class));
	}

	@Test
	void theBackOffIsBoundedAndExponential() {
		BackOffExecution execution = EventSerializationAutoConfiguration
				.backOff(4, java.time.Duration.ofSeconds(1), 2.0, java.time.Duration.ofSeconds(10)).start();
		List<Long> waits = new ArrayList<>();
		for (long wait = execution.nextBackOff(); wait != BackOffExecution.STOP; wait = execution.nextBackOff()) {
			waits.add(wait);
		}
		// Four attempts in all: the first delivery and three retries.
		assertThat(waits).containsExactly(1000L, 2000L, 4000L);

		BackOffExecution capped = EventSerializationAutoConfiguration
				.backOff(8, java.time.Duration.ofSeconds(1), 2.0, java.time.Duration.ofSeconds(10)).start();
		long last = 0;
		for (long wait = capped.nextBackOff(); wait != BackOffExecution.STOP; wait = capped.nextBackOff()) {
			last = wait;
		}
		assertThat(last).isEqualTo(10_000L);
	}

	@Test
	void theApplicationsOwnErrorHandlerReplacesIt() {
		CommonErrorHandler own = mock(CommonErrorHandler.class);
		runner.withBean(CommonErrorHandler.class, () -> own).run(context -> {
			assertThat(context).doesNotHaveBean(DefaultErrorHandler.class);
			assertThat(context.getBean(CommonErrorHandler.class)).isSameAs(own);
		});
	}

	@Test
	void aFailureCausedByTheDatabaseBeingUnreachableIsRetriedWithoutLimit() {
		Exception wrapped = new org.springframework.kafka.listener.ListenerExecutionFailedException("listener",
				new RuntimeException("outer", new org.springframework.dao.QueryTimeoutException("timeout")));
		Exception[] transients = { wrapped,
				new org.springframework.dao.DataAccessResourceFailureException("down"),
				new org.springframework.jdbc.CannotGetJdbcConnectionException("no connection"),
				new org.springframework.transaction.CannotCreateTransactionException("no transaction") };
		for (Exception exception : transients) {
			assertThat(EventSerializationAutoConfiguration.databaseUnreachable(exception)).as(exception.toString()).isTrue();
		}

		BackOffExecution execution = EventSerializationAutoConfiguration
				.unboundedBackOff(java.time.Duration.ofSeconds(1), 2.0, java.time.Duration.ofSeconds(10)).start();
		long last = 0;
		for (int i = 0; i < 1000; i++) {
			last = execution.nextBackOff();
			assertThat(last).isNotEqualTo(BackOffExecution.STOP);
		}
		assertThat(last).as("still capped at max-interval").isEqualTo(10_000L);
	}

	@Test
	void everyOtherFailureKeepsTheBoundedPolicy() {
		assertThat(EventSerializationAutoConfiguration.databaseUnreachable(new IllegalStateException("bad record"))).isFalse();
		assertThat(EventSerializationAutoConfiguration.databaseUnreachable(
				new org.springframework.kafka.listener.ListenerExecutionFailedException("listener",
						new org.springframework.dao.DataIntegrityViolationException("duplicate")))).isFalse();
	}

}
