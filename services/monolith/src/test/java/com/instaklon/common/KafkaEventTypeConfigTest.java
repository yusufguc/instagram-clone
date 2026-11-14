package com.instaklon.common;

import com.instaklon.events.EventTypes;
import com.instaklon.events.notification.NotificationEvent;
import com.instaklon.events.notification.NotificationType;
import com.instaklon.events.post.PostUploadedEvent;
import org.apache.kafka.common.header.Headers;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.kafka.support.serializer.JsonSerializer;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KafkaEventTypeConfigTest {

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
		Object[] events = { new PostUploadedEvent(1L, 2L, "m/1"),
				new NotificationEvent(NotificationType.FOLLOW, 1L, 2L, null, UUID.randomUUID()) };
		try (JsonSerializer<Object> serializer = KafkaEventTypeConfig.eventSerializer();
				JsonDeserializer<Object> deserializer = configured(KafkaEventTypeConfig.eventDeserializer())) {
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
		try (JsonDeserializer<Object> deserializer = configured(KafkaEventTypeConfig.eventDeserializer())) {
			for (EventTypes.Entry entry : EventTypes.entries()) {
				Headers headers = new RecordHeaders().add("__TypeId__", entry.legacyClassName().getBytes(StandardCharsets.UTF_8));
				byte[] json = (entry.type() == PostUploadedEvent.class ? "{\"postId\":4}"
						: "{\"type\":\"LIKE\",\"recipientUserId\":1,\"actorUserId\":2,\"postId\":3}").getBytes(StandardCharsets.UTF_8);

				assertThat(deserializer.deserialize("t", headers, json)).isInstanceOf(entry.type());
			}
		}
	}

	@Test
	void aHeaderNamingAnyOtherClassIsNotTrusted() {
		try (JsonDeserializer<Object> deserializer = configured(KafkaEventTypeConfig.eventDeserializer())) {
			Headers headers = new RecordHeaders().add("__TypeId__", "java.lang.ProcessBuilder".getBytes(StandardCharsets.UTF_8));

			assertThatThrownBy(() -> deserializer.deserialize("t", headers, "{}".getBytes(StandardCharsets.UTF_8)))
					.isInstanceOf(RuntimeException.class);
		}
	}

}
