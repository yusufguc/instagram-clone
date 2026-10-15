package com.instaklon.common;

/**
 * Shared rules for list endpoints: lists are walked with a {@code limit} and an optional
 * {@code before} id ("only items older than this one"). Ids grow with time, so walking by id
 * neither repeats nor skips items when new ones arrive meanwhile, which page numbers would.
 */
public final class Paging {

	public static final int MAX_LIMIT = 100;

	private Paging() {
	}

	/** A limit outside 1..MAX_LIMIT (including 0 and negatives) is pulled to the nearest bound. */
	public static int clamp(int limit) {
		return Math.max(1, Math.min(limit, MAX_LIMIT));
	}

	/** Exclusive upper bound for the id column; no cursor means "from the newest". */
	public static long before(Long before) {
		return before == null ? Long.MAX_VALUE : before;
	}

}
