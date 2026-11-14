package com.instaklon.common;

import com.instaklon.events.EventTypes;
import org.springframework.boot.kafka.autoconfigure.DefaultKafkaConsumerFactoryCustomizer;
import org.springframework.boot.kafka.autoconfigure.DefaultKafkaProducerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.support.mapping.DefaultJackson2JavaTypeMapper;
import org.springframework.kafka.support.mapping.Jackson2JavaTypeMapper;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.kafka.support.serializer.JsonSerializer;

/**
 * Puts the logical event type name from {@link EventTypes} in the {@code __TypeId__} header instead of a Java
 * class name, built from the registry so there is no second list to keep in step.
 *
 * Reading also accepts the old class-name headers, so messages already in a topic when this version is deployed
 * are still understood. Names that are not registered are not trusted, so nothing else is instantiated from a
 * header.
 */
@Configuration
@SuppressWarnings("unchecked")
public class KafkaEventTypeConfig {

	@Bean
	public DefaultKafkaProducerFactoryCustomizer eventTypeProducerCustomizer() {
		return factory -> ((DefaultKafkaProducerFactory<Object, Object>) factory)
				.setValueSerializerSupplier(KafkaEventTypeConfig::eventSerializer);
	}

	@Bean
	public DefaultKafkaConsumerFactoryCustomizer eventTypeConsumerCustomizer() {
		return factory -> ((DefaultKafkaConsumerFactory<Object, Object>) factory)
				.setValueDeserializerSupplier(KafkaEventTypeConfig::eventDeserializer);
	}

	static JsonSerializer<Object> eventSerializer() {
		DefaultJackson2JavaTypeMapper mapper = new DefaultJackson2JavaTypeMapper();
		mapper.setIdClassMapping(EventTypes.byName());
		JsonSerializer<Object> serializer = new JsonSerializer<>();
		serializer.setTypeMapper(mapper);
		return serializer;
	}

	static JsonDeserializer<Object> eventDeserializer() {
		DefaultJackson2JavaTypeMapper mapper = new DefaultJackson2JavaTypeMapper();
		mapper.setIdClassMapping(EventTypes.byNameOrLegacy());
		mapper.setTypePrecedence(Jackson2JavaTypeMapper.TypePrecedence.TYPE_ID);
		JsonDeserializer<Object> deserializer = new JsonDeserializer<>();
		deserializer.setTypeMapper(mapper);
		deserializer.setUseTypeHeaders(true);
		return deserializer;
	}

}
