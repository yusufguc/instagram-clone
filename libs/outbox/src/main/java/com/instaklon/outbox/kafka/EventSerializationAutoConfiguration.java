package com.instaklon.outbox.kafka;

import com.instaklon.events.EventTypes;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.kafka.autoconfigure.DefaultKafkaConsumerFactoryCustomizer;
import org.springframework.boot.kafka.autoconfigure.DefaultKafkaProducerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.ExponentialBackOff;
import org.springframework.kafka.support.mapping.DefaultJackson2JavaTypeMapper;
import org.springframework.kafka.support.mapping.Jackson2JavaTypeMapper;
import org.springframework.kafka.support.serializer.ErrorHandlingDeserializer;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.kafka.support.serializer.JsonSerializer;
import org.apache.kafka.common.TopicPartition;

import java.sql.SQLRecoverableException;
import java.sql.SQLTransientException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The Kafka wire format and failure policy every service shares, so two services cannot disagree on either.
 *
 * <ul>
 * <li><b>Type names.</b> The logical event type name from {@link EventTypes} goes in the {@code __TypeId__} header
 * instead of a Java class name, built from the registry so there is no second list to keep in step. Reading also
 * accepts the old class-name headers, so messages already in a topic are still understood. Names that are not
 * registered are not trusted, so nothing else is instantiated from a header.</li>
 * <li><b>Unreadable messages.</b> The value deserializer is wrapped in {@link ErrorHandlingDeserializer}: a message
 * that cannot be read reaches the error handler as a failure instead of failing the poll again and again forever.</li>
 * <li><b>Failing messages.</b> A {@link DefaultErrorHandler} retries a failing record a bounded number of times
 * (exponential back-off) and then publishes it to {@code <topic>.DLT} and moves on. Unreadable messages are not
 * retried: they go straight to the dead-letter topic. The exception is a failure caused by the database being
 * unreachable: that is retried without limit (same back-off, capped at max-interval) and never dead-lettered, so a
 * record is not lost because the database blinked; the partition waits.</li>
 * </ul>
 *
 * Properties: {@code app.kafka.error-handler.max-attempts} (4, the first delivery included),
 * {@code initial-interval} (PT1S), {@code multiplier} (2.0), {@code max-interval} (PT10S).
 * A service that defines its own {@link CommonErrorHandler} replaces the handler.
 */
@AutoConfiguration(afterName = "org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration")
@SuppressWarnings("unchecked")
public class EventSerializationAutoConfiguration {

	public static final String DLT_SUFFIX = ".DLT";

	@Bean
	public DefaultKafkaProducerFactoryCustomizer eventTypeProducerCustomizer() {
		return factory -> ((DefaultKafkaProducerFactory<Object, Object>) factory)
				.setValueSerializerSupplier(EventSerializationAutoConfiguration::eventSerializer);
	}

	@Bean
	public DefaultKafkaConsumerFactoryCustomizer eventTypeConsumerCustomizer() {
		return factory -> ((DefaultKafkaConsumerFactory<Object, Object>) factory)
				.setValueDeserializerSupplier(() -> new ErrorHandlingDeserializer<>(eventDeserializer()));
	}

	@Bean
	@ConditionalOnMissingBean(CommonErrorHandler.class)
	public DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, Object> kafkaTemplate,
			@Value("${app.kafka.error-handler.max-attempts:4}") int maxAttempts,
			@Value("${app.kafka.error-handler.initial-interval:PT1S}") Duration initialInterval,
			@Value("${app.kafka.error-handler.multiplier:2.0}") double multiplier,
			@Value("${app.kafka.error-handler.max-interval:PT10S}") Duration maxInterval) {
		// A record that could not be deserialised has no value, only the original bytes: those must be sent as they
		// are (a JSON serializer would encode them a second time), by a template of their own.
		// Copied from the application's own factory (not built from KafkaProperties) so that it talks to the same
		// brokers however they were configured, service connections included.
		if (!(kafkaTemplate.getProducerFactory() instanceof DefaultKafkaProducerFactory<String, Object> mainFactory)) {
			throw new IllegalStateException("the dead-letter publisher needs a DefaultKafkaProducerFactory");
		}
		DefaultKafkaProducerFactory<String, byte[]> rawFactory = (DefaultKafkaProducerFactory<String, byte[]>) (DefaultKafkaProducerFactory<?, ?>) mainFactory
				.copyWithConfigurationOverride(Map.of());
		rawFactory.setValueSerializerSupplier(ByteArraySerializer::new);
		Map<Class<?>, KafkaOperations<?, ?>> templates = new LinkedHashMap<>();
		templates.put(byte[].class, new KafkaTemplate<>(rawFactory));
		templates.put(Object.class, kafkaTemplate);
		// Partition -1 lets the producer choose: the dead-letter topic need not have as many partitions as the source.
		DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(templates,
				(record, exception) -> new TopicPartition(record.topic() + DLT_SUFFIX, -1));

		// DefaultErrorHandler already treats DeserializationException (and conversion errors) as not retryable.
		BackOff bounded = backOff(maxAttempts, initialInterval, multiplier, maxInterval);
		DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, bounded);
		// One user's registration must not be lost because the database blinked: a record that fails only because the
		// database cannot be reached is retried for as long as it takes, with the same capped back-off, and so never
		// reaches the dead-letter recoverer. The partition waiting meanwhile is the price, and it is intended: the
		// order of the records is kept, and everything that follows would hit the same database anyway.
		BackOff unbounded = unboundedBackOff(initialInterval, multiplier, maxInterval);
		handler.setBackOffFunction((record, exception) -> databaseUnreachable(exception) ? unbounded : null);
		return handler;
	}

	/** The same exponential steps, but never stops. Returning null from the back-off function means "use the bounded one". */
	static ExponentialBackOff unboundedBackOff(Duration initialInterval, double multiplier, Duration maxInterval) {
		ExponentialBackOff backOff = new ExponentialBackOff(initialInterval.toMillis(), multiplier);
		backOff.setMaxInterval(maxInterval.toMillis());
		backOff.setMaxElapsedTime(Long.MAX_VALUE);
		return backOff;
	}

	/** True when the exception, or any cause of it, says the database is (briefly) not there rather than the record being bad. */
	static boolean databaseUnreachable(Throwable exception) {
		for (Throwable cause = exception; cause != null; cause = cause.getCause() == cause ? null : cause.getCause()) {
			if (cause instanceof TransientDataAccessException || cause instanceof DataAccessResourceFailureException
					|| cause instanceof CannotGetJdbcConnectionException || cause instanceof CannotCreateTransactionException
					|| cause instanceof SQLTransientException || cause instanceof SQLRecoverableException) {
				return true;
			}
		}
		return false;
	}

	static ExponentialBackOffWithMaxRetries backOff(int maxAttempts, Duration initialInterval, double multiplier,
			Duration maxInterval) {
		ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(Math.max(0, maxAttempts - 1));
		backOff.setInitialInterval(initialInterval.toMillis());
		backOff.setMultiplier(multiplier);
		backOff.setMaxInterval(maxInterval.toMillis());
		return backOff;
	}

	public static JsonSerializer<Object> eventSerializer() {
		DefaultJackson2JavaTypeMapper mapper = new DefaultJackson2JavaTypeMapper();
		mapper.setIdClassMapping(EventTypes.byName());
		JsonSerializer<Object> serializer = new JsonSerializer<>();
		serializer.setTypeMapper(mapper);
		return serializer;
	}

	public static JsonDeserializer<Object> eventDeserializer() {
		DefaultJackson2JavaTypeMapper mapper = new DefaultJackson2JavaTypeMapper();
		mapper.setIdClassMapping(EventTypes.byNameOrLegacy());
		mapper.setTypePrecedence(Jackson2JavaTypeMapper.TypePrecedence.TYPE_ID);
		JsonDeserializer<Object> deserializer = new JsonDeserializer<>();
		deserializer.setTypeMapper(mapper);
		deserializer.setUseTypeHeaders(true);
		return deserializer;
	}

}
