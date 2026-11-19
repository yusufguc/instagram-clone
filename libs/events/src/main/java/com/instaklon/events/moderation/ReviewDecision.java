package com.instaklon.events.moderation;

/** What an admin decided about a post in the review queue. */
public enum ReviewDecision {
	/** FLAGGED to PUBLISHED. */
	APPROVED,
	/** FLAGGED to REJECTED. */
	REJECTED,
	/** REJECTED to PUBLISHED (undoes a rejection by the model or by an admin). */
	RESTORED
}
