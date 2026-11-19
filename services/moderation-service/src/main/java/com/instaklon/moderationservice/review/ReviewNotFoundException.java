package com.instaklon.moderationservice.review;

/** The review has never seen this post (never flagged or rejected, or not seeded). */
public class ReviewNotFoundException extends RuntimeException {

	public ReviewNotFoundException(String message) {
		super(message);
	}

}
