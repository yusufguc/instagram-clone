package com.instaklon.mediaservice;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/** Who uploaded what (table media_objects). */
@Repository
public class OwnershipRepository {

	private final JdbcClient jdbc;

	OwnershipRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * The thumbnail key (empty string when it has none) of the object, when it exists and belongs to this user; empty
	 * when there is no such row or it belongs to someone else.
	 */
	public Optional<String> thumbnailKeyIfOwnedBy(String mediaKey, long userId) {
		return jdbc.sql("SELECT coalesce(thumbnail_key, '') FROM media_objects WHERE media_key = :key AND owner_user_id = :userId")
				.param("key", mediaKey).param("userId", userId).query(String.class).optional();
	}

}
