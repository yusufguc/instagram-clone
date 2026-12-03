package com.instaklon.events;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.instaklon.events.identity.IdentityImportEnd;
import com.instaklon.events.identity.IdentityImportedLink;
import com.instaklon.events.identity.IdentityImportedToken;
import com.instaklon.events.identity.IdentityImportedUser;
import com.instaklon.events.media.MediaImportedEvent;
import com.instaklon.events.moderation.ModerationVerdict;
import com.instaklon.events.moderation.PostModeratedEvent;
import com.instaklon.events.moderation.PostReviewedEvent;
import com.instaklon.events.moderation.ReviewDecision;
import com.instaklon.events.moderation.ReviewItemSeededEvent;
import com.instaklon.events.notification.NotificationEvent;
import com.instaklon.events.notification.NotificationImportedEvent;
import com.instaklon.events.notification.NotificationType;
import com.instaklon.events.post.PostUploadedEvent;
import com.instaklon.events.user.UserEvent;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EventTypesTest {

	private static final ObjectMapper JSON = new ObjectMapper();

	private static final List<Object> SAMPLES = List.of(
			new PostUploadedEvent(7L, 3L, "posts/abc.png", "ayse", "sunset", 1_700_000_000_123L, "posts/t_abc.png"),
			new NotificationEvent(NotificationType.LIKE, 1L, 2L, 3L, UUID.randomUUID()),
			new PostModeratedEvent(7L, ModerationVerdict.FLAGGED, 0.55),
			new PostReviewedEvent(7L, ReviewDecision.REJECTED, 9L, 1_700_000_000_456L),
			new ReviewItemSeededEvent(7L, 3L, "ayse", "sunset", "posts/abc.png", 1_700_000_000_123L, ModerationVerdict.FLAGGED),
			new UserEvent(7L, "ayse"),
			new NotificationImportedEvent(UUID.randomUUID(), 7L, NotificationType.LIKE, 3L, 9L, true, 1_700_000_000_789L),
			new MediaImportedEvent("posts/abc.png", "posts/t_abc.png", 3L, 7L, 1_700_000_000_123L),
			new IdentityImportedUser("run-1", 7L, "ayse", "a@x.io", "$2a$10$abc", "USER", 1_700_000_000_123_456L),
			new IdentityImportedToken("run-1", 11L, 7L, "nonce", 1_700_000_000_123_456L, false, 1_700_000_000_123_456L, null),
			new IdentityImportedLink("run-1", 11L, 12L),
			new IdentityImportEnd("run-1", 1, 2, 1));

	@Test
	void everyRegisteredTypeHasASampleHere() {
		// Adding an event type must add a sample above, so it takes part in the round trip.
		assertThat(SAMPLES.stream().map(Object::getClass).toList())
				.containsExactlyInAnyOrderElementsOf(EventTypes.entries().stream().map(EventTypes.Entry::type).toList());
	}

	@Test
	void everyRegisteredTypeRoundTripsThroughItsLogicalName() throws Exception {
		for (Object event : SAMPLES) {
			String name = EventTypes.nameOf(event.getClass());
			String json = JSON.writeValueAsString(event);

			Object back = JSON.readValue(json, EventTypes.classOf(name));

			assertThat(back).as(name).isEqualTo(event);
		}
	}

	@Test
	void logicalNamesAreTheDocumentedOnes() {
		assertThat(EventTypes.nameOf(PostUploadedEvent.class)).isEqualTo("post-uploaded");
		assertThat(EventTypes.nameOf(NotificationEvent.class)).isEqualTo("notification");
		assertThat(EventTypes.nameOf(PostModeratedEvent.class)).isEqualTo("post-moderated");
		assertThat(Topics.POST_MODERATED).isEqualTo("post-moderated");
	}

	@Test
	void namesAndLegacyNamesAreUniqueAndNeverLookLikeClassNames() {
		List<String> names = EventTypes.entries().stream().map(EventTypes.Entry::name).toList();
		assertThat(new HashSet<>(names)).hasSameSizeAs(names);
		assertThat(names).noneMatch(name -> name.contains("."));
		assertThat(EventTypes.byNameOrLegacy()).hasSize(names.size() + 2);
	}

	@Test
	void postModeratedHasNoLegacyAlias() {
		assertThat(EventTypes.entries()).filteredOn(entry -> entry.type() == PostModeratedEvent.class)
				.singleElement().satisfies(entry -> assertThat(entry.legacyClassName()).isNull());
		assertThat(EventTypes.resolve("post-moderated")).isEqualTo(PostModeratedEvent.class);
	}

	@Test
	void anUnregisteredClassIsRejected() {
		assertThatThrownBy(() -> EventTypes.nameOf(String.class)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void anUnknownNameIsRejected() {
		assertThatThrownBy(() -> EventTypes.classOf("java.lang.String")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> EventTypes.resolve("java.lang.String")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> EventTypes.resolve("nope")).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void legacyClassNamesStillResolveButOnlyForReading() {
		assertThat(EventTypes.resolve("com.instaklon.post.event.PostUploadedEvent")).isEqualTo(PostUploadedEvent.class);
		assertThat(EventTypes.resolve("com.instaklon.notification.event.NotificationEvent")).isEqualTo(NotificationEvent.class);
		assertThat(EventTypes.byName()).doesNotContainKey("com.instaklon.post.event.PostUploadedEvent");
		assertThatThrownBy(() -> EventTypes.classOf("com.instaklon.post.event.PostUploadedEvent"))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void aMessageFromBeforeTheNewFieldsStillDeserialises() throws Exception {
		PostUploadedEvent old = JSON.readValue("{\"postId\":5}", PostUploadedEvent.class);

		assertThat(old).isEqualTo(new PostUploadedEvent(5L, null, null, null, null, null, null));
	}

	@Test
	void aMessageFromBeforeTheDisplayFieldsStillDeserialises() throws Exception {
		// What the monolith sent in v1: author and media key, but no username, caption or time.
		PostUploadedEvent v1 = JSON.readValue("{\"postId\":5,\"authorId\":3,\"mediaKey\":\"posts/a.png\"}", PostUploadedEvent.class);

		assertThat(v1).isEqualTo(new PostUploadedEvent(5L, 3L, "posts/a.png", null, null, null, null));
	}

	@Test
	void aMessageFromBeforeTheThumbnailKeyStillDeserialises() throws Exception {
		PostUploadedEvent v2 = JSON.readValue("{\"postId\":5,\"authorId\":3,\"mediaKey\":\"posts/a.png\",\"authorUsername\":\"ayse\","
				+ "\"caption\":\"c\",\"createdAtMillis\":9}", PostUploadedEvent.class);

		assertThat(v2).isEqualTo(new PostUploadedEvent(5L, 3L, "posts/a.png", "ayse", "c", 9L, null));
	}

	@Test
	void mediaImportsTopicAndNameAreTheDocumentedOnes() throws Exception {
		assertThat(EventTypes.nameOf(MediaImportedEvent.class)).isEqualTo("media-imported");
		assertThat(Topics.MEDIA_IMPORTS).isEqualTo("media-imports");
		assertThat(EventTypes.resolve("media-imported")).isEqualTo(MediaImportedEvent.class);
		MediaImportedEvent noThumbnail = new MediaImportedEvent("posts/a.png", null, 3L, 7L, 1_700_000_000_000L);
		String json = JSON.writeValueAsString(noThumbnail);
		assertThat(json).contains("\"createdAtMillis\":1700000000000");
		assertThat(JSON.readValue(json, MediaImportedEvent.class)).isEqualTo(noThumbnail);
	}

	@Test
	void aFieldAddedByALaterVersionDoesNotBreakAnOlderReader() throws Exception {
		PostUploadedEvent read = JSON.readerFor(PostUploadedEvent.class)
				.without(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
				.readValue("{\"postId\":5,\"somethingNew\":true}");

		assertThat(read.postId()).isEqualTo(5L);
	}

	@Test
	void reviewTopicsAndNamesAreTheDocumentedOnes() {
		assertThat(EventTypes.nameOf(PostReviewedEvent.class)).isEqualTo("post-reviewed");
		assertThat(EventTypes.nameOf(ReviewItemSeededEvent.class)).isEqualTo("review-item-seeded");
		assertThat(Topics.POST_REVIEWED).isEqualTo("post-reviewed");
		assertThat(Topics.REVIEW_ITEM_SEEDED).isEqualTo("review-item-seeded");
	}

	@Test
	void userEventsTopicAndNameAreTheDocumentedOnes() {
		assertThat(EventTypes.nameOf(UserEvent.class)).isEqualTo("user");
		assertThat(Topics.USER_EVENTS).isEqualTo("user-events");
		assertThat(EventTypes.resolve("user")).isEqualTo(UserEvent.class);
	}

	@Test
	void aUserEventWithAFieldAddedLaterStillDeserialisesForAnOlderReader() throws Exception {
		UserEvent read = JSON.readerFor(UserEvent.class)
				.without(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
				.readValue("{\"userId\":5,\"username\":\"ayse\",\"displayName\":\"Ayse\"}");

		assertThat(read).isEqualTo(new UserEvent(5L, "ayse"));
	}

	@Test
	void notificationImportsTopicAndNameAreTheDocumentedOnes() {
		assertThat(EventTypes.nameOf(NotificationImportedEvent.class)).isEqualTo("notification-imported");
		assertThat(Topics.NOTIFICATION_IMPORTS).isEqualTo("notification-imports");
		assertThat(EventTypes.resolve("notification-imported")).isEqualTo(NotificationImportedEvent.class);
	}

	@Test
	void aNotificationImportedEventKeepsItsNullablesAndTimeAsEpochMillis() throws Exception {
		NotificationImportedEvent event = new NotificationImportedEvent(UUID.fromString("00000000-0000-0000-0000-000000000001"),
				7L, NotificationType.FOLLOW, null, null, false, 1_700_000_000_000L);

		String json = JSON.writeValueAsString(event);

		assertThat(json).contains("\"createdAtMillis\":1700000000000").contains("\"read\":false")
				.contains("\"eventId\":\"00000000-0000-0000-0000-000000000001\"");
		assertThat(JSON.readValue(json, NotificationImportedEvent.class)).isEqualTo(event);
	}

	@Test
	void aNotificationImportedEventFromALaterVersionStillDeserialisesForAnOlderReader() throws Exception {
		NotificationImportedEvent read = JSON.readerFor(NotificationImportedEvent.class)
				.without(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
				.readValue("{\"eventId\":\"00000000-0000-0000-0000-000000000002\",\"recipientUserId\":5,\"type\":\"LIKE\",\"read\":true,\"createdAtMillis\":1,\"extra\":1}");

		assertThat(read.recipientUserId()).isEqualTo(5L);
		assertThat(read.read()).isTrue();
	}

}
