package com.instaklon.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.instaklon.events.EventTypes;

/**
 * Where an event is "published": it is written to the outbox, joining the caller's transaction when there is
 * one (so it is saved or discarded together with the change that causes it), and sent to Kafka later by the
 * {@link OutboxRelay}. Callers never wait on Kafka.
 */
public class OutboxPublisher {

	private static final ObjectMapper JSON = new ObjectMapper();

	private final OutboxRepository outboxRepository;

	private final OutboxTracing tracing;

	public OutboxPublisher(OutboxRepository outboxRepository) {
		this(outboxRepository, OutboxTracing.NONE);
	}

	public OutboxPublisher(OutboxRepository outboxRepository, OutboxTracing tracing) {
		this.outboxRepository = outboxRepository;
		this.tracing = tracing;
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
					.traceParent(tracing.capture())
					.build());
		}
		catch (JsonProcessingException e) {
			throw new IllegalArgumentException("event cannot be serialized: " + event, e);
		}
	}

}
