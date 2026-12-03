package com.instaklon.events;

import com.instaklon.events.identity.IdentityImportEnd;
import com.instaklon.events.identity.IdentityImportedLink;
import com.instaklon.events.identity.IdentityImportedToken;
import com.instaklon.events.identity.IdentityImportedUser;
import com.instaklon.events.media.MediaImportedEvent;
import com.instaklon.events.moderation.PostModeratedEvent;
import com.instaklon.events.moderation.PostReviewedEvent;
import com.instaklon.events.moderation.ReviewItemSeededEvent;
import com.instaklon.events.notification.NotificationEvent;
import com.instaklon.events.notification.NotificationImportedEvent;
import com.instaklon.events.post.PostUploadedEvent;
import com.instaklon.events.user.UserEvent;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The single registry of event types: a stable logical name for each event class. The logical name, never a Java
 * class name, is what is stored in the outbox ({@code payload_type}) and carried in the Kafka {@code __TypeId__}
 * header, so services need not share packages and classes can be renamed or moved without breaking messages
 * already stored or in flight.
 *
 * <ul>
 * <li>{@value #POST_UPLOADED} -> {@link PostUploadedEvent}, on {@link Topics#POST_UPLOADED}</li>
 * <li>{@value #NOTIFICATION} -> {@link NotificationEvent}, on {@link Topics#NOTIFICATIONS}</li>
 * <li>{@value #POST_MODERATED} -> {@link PostModeratedEvent}, on {@link Topics#POST_MODERATED}</li>
 * <li>{@value #POST_REVIEWED} -> {@link PostReviewedEvent}, on {@link Topics#POST_REVIEWED}</li>
 * <li>{@value #REVIEW_ITEM_SEEDED} -> {@link ReviewItemSeededEvent}, on {@link Topics#REVIEW_ITEM_SEEDED}</li>
 * <li>{@value #USER} -> {@link UserEvent}, on {@link Topics#USER_EVENTS}</li>
 * <li>{@value #NOTIFICATION_IMPORTED} -> {@link NotificationImportedEvent}, on {@link Topics#NOTIFICATION_IMPORTS}</li>
 * <li>{@value #MEDIA_IMPORTED} -> {@link MediaImportedEvent}, on {@link Topics#MEDIA_IMPORTS}</li>
 * <li>{@value #IDENTITY_IMPORTED_USER}, {@value #IDENTITY_IMPORTED_TOKEN}, {@value #IDENTITY_IMPORTED_LINK}, {@value #IDENTITY_IMPORT_END}
 * -> {@link IdentityImportedUser}, {@link IdentityImportedToken}, {@link IdentityImportedLink}, {@link IdentityImportEnd},
 * on {@link Topics#IDENTITY_IMPORTS}</li>
 * </ul>
 *
 * Each entry also remembers the class name the type had before the registry existed ({@code legacyClassName}).
 * Rows and messages written by older versions carry it, and {@link #resolve(String)} still understands it.
 * Adding an event type means adding one entry to {@link #ENTRIES}; names are forever, so never reuse one.
 */
public final class EventTypes {

	public static final String POST_UPLOADED = "post-uploaded";
	public static final String NOTIFICATION = "notification";
	public static final String POST_MODERATED = "post-moderated";
	public static final String POST_REVIEWED = "post-reviewed";
	public static final String REVIEW_ITEM_SEEDED = "review-item-seeded";
	public static final String USER = "user";
	public static final String NOTIFICATION_IMPORTED = "notification-imported";
	public static final String MEDIA_IMPORTED = "media-imported";
	public static final String IDENTITY_IMPORTED_USER = "identity-imported-user";
	public static final String IDENTITY_IMPORTED_TOKEN = "identity-imported-token";
	public static final String IDENTITY_IMPORTED_LINK = "identity-imported-link";
	public static final String IDENTITY_IMPORT_END = "identity-import-end";

	/** One registered type. {@code legacyClassName} is null for types that never travelled under a class name. */
	public record Entry(String name, Class<?> type, String legacyClassName) {
	}

	private static final List<Entry> ENTRIES = List.of(
			new Entry(POST_UPLOADED, PostUploadedEvent.class, "com.instaklon.post.event.PostUploadedEvent"),
			new Entry(NOTIFICATION, NotificationEvent.class, "com.instaklon.notification.event.NotificationEvent"),
			// Born with the registry, so no legacy class name.
			new Entry(POST_MODERATED, PostModeratedEvent.class, null),
			new Entry(POST_REVIEWED, PostReviewedEvent.class, null),
			new Entry(REVIEW_ITEM_SEEDED, ReviewItemSeededEvent.class, null),
			new Entry(USER, UserEvent.class, null),
			new Entry(NOTIFICATION_IMPORTED, NotificationImportedEvent.class, null),
			new Entry(MEDIA_IMPORTED, MediaImportedEvent.class, null),
			new Entry(IDENTITY_IMPORTED_USER, IdentityImportedUser.class, null),
			new Entry(IDENTITY_IMPORTED_TOKEN, IdentityImportedToken.class, null),
			new Entry(IDENTITY_IMPORTED_LINK, IdentityImportedLink.class, null),
			new Entry(IDENTITY_IMPORT_END, IdentityImportEnd.class, null));

	private EventTypes() {
	}

	public static List<Entry> entries() {
		return ENTRIES;
	}

	/** Logical name of an event class; unknown classes are rejected. */
	public static String nameOf(Class<?> type) {
		for (Entry entry : ENTRIES) {
			if (entry.type() == type) {
				return entry.name();
			}
		}
		throw new IllegalArgumentException("not a registered event type: " + type.getName());
	}

	/** Class for a logical name only; unknown names are rejected. */
	public static Class<?> classOf(String name) {
		for (Entry entry : ENTRIES) {
			if (entry.name().equals(name)) {
				return entry.type();
			}
		}
		throw new IllegalArgumentException("unknown event type: " + name);
	}

	/** Class for a logical name or, for data written before the registry existed, a legacy class name. */
	public static Class<?> resolve(String nameOrLegacyClassName) {
		for (Entry entry : ENTRIES) {
			if (entry.name().equals(nameOrLegacyClassName) || nameOrLegacyClassName.equals(entry.legacyClassName())) {
				return entry.type();
			}
		}
		throw new IllegalArgumentException("unknown event type: " + nameOrLegacyClassName);
	}

	/** Logical name -> class, for writing. */
	public static Map<String, Class<?>> byName() {
		Map<String, Class<?>> map = new LinkedHashMap<>();
		ENTRIES.forEach(entry -> map.put(entry.name(), entry.type()));
		return Collections.unmodifiableMap(map);
	}

	/** Logical names and legacy class names -> class, for reading. */
	public static Map<String, Class<?>> byNameOrLegacy() {
		Map<String, Class<?>> map = new LinkedHashMap<>(byName());
		ENTRIES.stream().filter(entry -> entry.legacyClassName() != null)
				.forEach(entry -> map.put(entry.legacyClassName(), entry.type()));
		return Collections.unmodifiableMap(map);
	}

}
