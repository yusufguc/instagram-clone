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

	private Topics() {
	}

}
