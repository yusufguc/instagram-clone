package com.instaklon.moderationservice.review;

/** The post is in the review, but not in the state this decision starts from (decided already, or never flagged). */
public class ReviewConflictException extends RuntimeException {

	public ReviewConflictException(String message) {
		super(message);
	}

}
