package com.instaklon.events.identity;

/**
 * One refresh token row, without its link to the successor (that travels as an {@link IdentityImportedLink} after all
 * tokens, because the successor is a later row and the foreign key needs it to exist). The browser's cookie is built from
 * the id and the nonce, so keeping both keeps every session. {@code rotatedAtMicros} is null for a token never rotated.
 */
public record IdentityImportedToken(String runId, Long id, Long userId, String nonce, long expiresAtMicros, boolean revoked,
		long createdAtMicros, Long rotatedAtMicros) {
}
