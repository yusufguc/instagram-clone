package com.instaklon.mediaservice.cleanup;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The queries of the orphan cleanup (table media_objects). */
@Repository
public class MediaCleanupRepository {

	/** A photo and its thumbnail (null when it has none). */
	public record Row(String mediaKey, String thumbnailKey) {
	}

	private final JdbcClient jdbc;

	public MediaCleanupRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Of these keys (a batch), the ones that are in use: the photo or the thumbnail of a row that has a post, was ever
	 * claimed (a claimed row is never cleaned up), or was created at or after the cutoff.
	 */
	public Set<String> referencedAmong(Collection<String> keys, Instant cutoff) {
		Set<String> referenced = new HashSet<>();
		jdbc.sql("""
				SELECT media_key, thumbnail_key FROM media_objects
				WHERE (media_key IN (:keys) OR thumbnail_key IN (:keys))
				  AND (post_id IS NOT NULL OR claimed_at IS NOT NULL OR created_at >= :cutoff)
				""")
				.param("keys", keys).param("cutoff", Timestamp.from(cutoff))
				.query((rs, n) -> new Row(rs.getString(1), rs.getString(2))).list().forEach(row -> {
					referenced.add(row.mediaKey());
					if (row.thumbnailKey() != null) {
						referenced.add(row.thumbnailKey());
					}
				});
		return referenced;
	}

	/** Of these keys (a batch), the ones that any row references as photo or thumbnail, in whatever state the row is. */
	public Set<String> keysWithAnyRow(Collection<String> keys) {
		Set<String> found = new HashSet<>();
		jdbc.sql("SELECT media_key, thumbnail_key FROM media_objects WHERE media_key IN (:keys) OR thumbnail_key IN (:keys)")
				.param("keys", keys).query((rs, n) -> new Row(rs.getString(1), rs.getString(2))).list().forEach(row -> {
					found.add(row.mediaKey());
					if (row.thumbnailKey() != null) {
						found.add(row.thumbnailKey());
					}
				});
		return found;
	}

	/** Rows that have no post, were never claimed and were created before the cutoff. */
	public List<Row> orphanRows(Instant cutoff) {
		return jdbc.sql("""
				SELECT media_key, thumbnail_key FROM media_objects
				WHERE post_id IS NULL AND claimed_at IS NULL AND created_at < :cutoff
				""")
				.param("cutoff", Timestamp.from(cutoff)).query((rs, n) -> new Row(rs.getString(1), rs.getString(2))).list();
	}

	/**
	 * Deletes the row only if it is still an orphan (a row posted or claimed since the scan is left alone) and says
	 * whether it did. Meant to commit on its own: a claim that arrives before it keeps the row, one that arrives after finds
	 * no row, the same answer as for a missing key.
	 */
	public boolean deleteIfStillOrphan(String mediaKey) {
		return jdbc.sql("""
				DELETE FROM media_objects
				WHERE media_key = :key AND post_id IS NULL AND claimed_at IS NULL
				""")
				.param("key", mediaKey).update() > 0;
	}

}
