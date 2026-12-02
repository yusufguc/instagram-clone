package com.instaklon.mediaservice;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;

/** Who uploaded what (table media_objects). */
@Repository
public class OwnershipRepository {

	private final JdbcClient jdbc;

	OwnershipRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Records that this photo belongs to this user and, when known, which post uses it. One statement for both sources,
	 * the {@code post-uploaded} event (new posts, and the sweeper's repeats) and the {@code media-imports} copy (old
	 * posts), which can describe the same photo in either order, any number of times; every outcome is one row.
	 *
	 * <ul>
	 * <li>{@code ON CONFLICT (media_key)}: the key is the identity of the photo, so a second message about it updates the
	 * row instead of adding one or failing.</li>
	 * <li>{@code post_id = coalesce(new, old)}: a message that does not know the post must not erase the one a
	 * message that did know it already stored.</li>
	 * <li>{@code thumbnail_key = coalesce(new, old)}: same for the thumbnail; old post-uploaded messages carry none.</li>
	 * <li>{@code created_at = least(old, new)}: the photo was created once, whichever message is read first. The
	 * events carry the post's own creation time; the time this service first heard of it (now(), used when a message has
	 * no time) must never replace an earlier, truer one.</li>
	 * <li>{@code owner_user_id}: the first value stays. There is only ever one owner: the user who uploaded the photo
	 * (recorded by the upload, step 5, with no post yet) is the one the {@code post-uploaded} event names as author, because
	 * the monolith checked that before it accepted the key; a later message must not be able to hand the photo to anyone
	 * else.</li>
	 * </ul>
	 * A {@code null} post id is the upload itself: the photo exists, no post uses it yet.
	 */
	public void record(String mediaKey, String thumbnailKey, long ownerUserId, Long postId, Long createdAtMillis) {
		Instant createdAt = createdAtMillis == null ? Instant.now() : Instant.ofEpochMilli(createdAtMillis);
		jdbc.sql("""
				INSERT INTO media_objects (media_key, thumbnail_key, owner_user_id, post_id, created_at)
				VALUES (:key, :thumbnail, :owner, :post, :createdAt)
				ON CONFLICT (media_key) DO UPDATE SET
				    post_id = coalesce(EXCLUDED.post_id, media_objects.post_id),
				    thumbnail_key = coalesce(EXCLUDED.thumbnail_key, media_objects.thumbnail_key),
				    created_at = least(media_objects.created_at, EXCLUDED.created_at)
				""")
				.param("key", mediaKey).param("thumbnail", thumbnailKey).param("owner", ownerUserId).param("post", postId)
				.param("createdAt", java.sql.Timestamp.from(createdAt)).update();
	}

	/**
	 * The thumbnail key (empty string when it has none) of the object, when it exists and belongs to this user; empty
	 * when there is no such row or it belongs to someone else. Reads only; the gRPC call uses {@link #claimIfOwnedBy}.
	 */
	public Optional<String> thumbnailKeyIfOwnedBy(String mediaKey, long userId) {
		return jdbc.sql("SELECT coalesce(thumbnail_key, '') FROM media_objects WHERE media_key = :key AND owner_user_id = :userId")
				.param("key", mediaKey).param("userId", userId).query(String.class).optional();
	}

	/**
	 * Same answer as {@link #thumbnailKeyIfOwnedBy}, and an owner's answer also claims the photo
	 * ({@code claimed_at = now()}, ADR-0014 step 6): the caller is about to post it, and the post id reaches this service
	 * only later, by event, so the claim is what keeps the orphan cleanup away from it in between. One statement, one
	 * round trip; a row that is not the caller's is not touched.
	 */
	public Optional<String> claimIfOwnedBy(String mediaKey, long userId) {
		return jdbc.sql("""
				UPDATE media_objects SET claimed_at = now()
				WHERE media_key = :key AND owner_user_id = :userId
				RETURNING coalesce(thumbnail_key, '')
				""")
				.param("key", mediaKey).param("userId", userId).query(String.class).optional();
	}

}
