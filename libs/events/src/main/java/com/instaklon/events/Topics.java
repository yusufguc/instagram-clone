package com.instaklon.events;

/** Kafka topic names. The only place they are spelled out. */
public final class Topics {

	/** A post was uploaded and awaits moderation. Carries a {@link com.instaklon.events.post.PostUploadedEvent}. */
	public static final String POST_UPLOADED = "post-uploaded";

	/** Something a user should be told about. Carries a {@link com.instaklon.events.notification.NotificationEvent}. */
	public static final String NOTIFICATIONS = "notifications";

	/** moderation-service scored a post. Carries a {@link com.instaklon.events.moderation.PostModeratedEvent}. */
	public static final String POST_MODERATED = "post-moderated";

	/** An admin decided about a post. Carries a {@link com.instaklon.events.moderation.PostReviewedEvent}. */
	public static final String POST_REVIEWED = "post-reviewed";

	/** A post that was FLAGGED or REJECTED before the queue moved. Carries a {@link com.instaklon.events.moderation.ReviewItemSeededEvent}. */
	public static final String REVIEW_ITEM_SEEDED = "review-item-seeded";

	/**
	 * The current state of a user, one message per user, key = user id. A compacted topic (ADR-0013): only the latest
	 * message per key is kept, so it can be read from the start at any time. Carries a {@link com.instaklon.events.user.UserEvent}.
	 */
	public static final String USER_EVENTS = "user-events";

	/**
	 * Every notification the monolith had stored when notification-service took over the reads, copied once (ADR-0013,
	 * step 3). A normal topic, not compacted: it is a one-time copy, not the current state of something. Carries a
	 * {@link com.instaklon.events.notification.NotificationImportedEvent}.
	 */
	public static final String NOTIFICATION_IMPORTS = "notification-imports";

	/**
	 * Every photo the monolith had stored when media-service started to record ownership, copied once (ADR-0014, step 2).
	 * A normal topic, not compacted, like {@link #NOTIFICATION_IMPORTS}. Carries a
	 * {@link com.instaklon.events.media.MediaImportedEvent}.
	 */
	public static final String MEDIA_IMPORTS = "media-imports";

	/**
	 * The accounts and refresh tokens the monolith copies to identity-service when accounts move (ADR-0017, step 4): one run
	 * at a time, every message tagged with the run id, one partition so the order holds (users, tokens, links, end marker).
	 * Not outbox traffic: it carries password hashes, so the topic is created for the copy, kept for an hour at most and deleted
	 * once identity has read it. Carries {@link com.instaklon.events.identity.IdentityImportedUser} and its siblings.
	 */
	public static final String IDENTITY_IMPORTS = "identity-imports";

	private Topics() {
	}

}
