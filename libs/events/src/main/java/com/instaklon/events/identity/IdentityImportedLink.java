package com.instaklon.events.identity;

/** A rotated token points at the token that replaced it ({@code refresh_tokens.replaced_by_id}); sent after every token row. */
public record IdentityImportedLink(String runId, Long tokenId, Long replacedById) {
}
