package com.instaklon.events.identity;

/**
 * One account the monolith copies to identity-service (ADR-0017, step 4): the credentials, with the id it already has.
 * {@code runId} names the copy this message belongs to. Times are epoch microseconds (what Postgres stores), because the
 * copy should be exact and a millisecond would round it. Only accounts with a password hash are copied: a row the monolith
 * only learned of from user-events has no credentials.
 */
public record IdentityImportedUser(String runId, Long id, String username, String email, String passwordHash, String role,
		long createdAtMicros) {

	/** Never prints the password hash: a failing listener or a log line must not leak it. */
	@Override
	public String toString() {
		return "IdentityImportedUser[runId=" + runId + ", id=" + id + ", username=" + username + "]";
	}

}
