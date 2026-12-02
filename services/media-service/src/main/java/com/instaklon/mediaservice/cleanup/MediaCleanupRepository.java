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
	 * Of these keys (a batch), the ones that are in use: the photo or the thumbnail of a row that has a post, was claimed
	 * at or after the cutoff, or was created at or after it.
	 */
	public Set<String> referencedAmong(Collection<String> keys, Instant cutoff) {
		Set<String> referenced = new HashSet<>();
		jdbc.sql("""
				SELECT media_key, thumbnail_key FROM media_objects
				WHERE (media_key IN (:keys) OR thumbnail_key IN (:keys))
				  AND (post_id IS NOT NULL OR claimed_at >= :cutoff OR created_at >= :cutoff)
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

	/** Rows that have no post, were created before the cutoff and were not claimed at or after it. */
	public List<Row> orphanRows(Instant cutoff) {
		return jdbc.sql("""
				SELECT media_key, thumbnail_key FROM media_objects
				WHERE post_id IS NULL AND created_at < :cutoff AND (claimed_at IS NULL OR claimed_at < :cutoff)
				""")
				.param("cutoff", Timestamp.from(cutoff)).query((rs, n) -> new Row(rs.getString(1), rs.getString(2))).list();
	}

	/**
	 * Deletes the row only if it is still an orphan (a row posted or claimed since the scan is left alone) and says
	 * whether it did. The row stays locked until the caller's transaction ends, so a claim that arrives meanwhile waits and
	 * then finds no row, the same answer as for a missing key.
	 */
	public boolean deleteIfStillOrphan(String mediaKey, Instant cutoff) {
		return jdbc.sql("""
				DELETE FROM media_objects
				WHERE media_key = :key AND post_id IS NULL AND (claimed_at IS NULL OR claimed_at < :cutoff)
				""")
				.param("key", mediaKey).param("cutoff", Timestamp.from(cutoff)).update() > 0;
	}

}
