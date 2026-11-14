package com.instaklon.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.instaklon.events.EventTypes;
import org.springframework.stereotype.Component;

/**
 * Where an event is "published": it is written to the outbox, joining the caller's transaction when there is
 * one (so it is saved or discarded together with the change that causes it), and sent to Kafka later by the
 * {@link OutboxRelay}. Callers never wait on Kafka.
 */
@Component
public class OutboxPublisher {

	private static final ObjectMapper JSON = new ObjectMapper();

	private final OutboxRepository outboxRepository;

	public OutboxPublisher(OutboxRepository outboxRepository) {
		this.outboxRepository = outboxRepository;
	}

	/** Stores the event under its logical type name; an unregistered class is an {@link IllegalArgumentException}. */
	public void publish(String topic, String key, Object event) {
		String type = EventTypes.nameOf(event.getClass());
		try {
			outboxRepository.save(OutboxEvent.builder()
					.topic(topic)
					.eventKey(key)
					.payloadType(type)
					.payload(JSON.writeValueAsString(event))
					.build());
		}
		catch (JsonProcessingException e) {
			throw new IllegalArgumentException("event cannot be serialized: " + event, e);
		}
	}

}
