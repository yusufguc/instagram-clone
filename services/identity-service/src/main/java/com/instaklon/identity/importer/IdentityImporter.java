package com.instaklon.identity.importer;

import com.instaklon.events.identity.IdentityImportEnd;
import com.instaklon.events.identity.IdentityImportedLink;
import com.instaklon.events.identity.IdentityImportedToken;
import com.instaklon.events.identity.IdentityImportedUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Step 4 of ADR-0017, the receiving side of the copy of the monolith's accounts and refresh tokens. Every method is one
 * transaction, so a message is applied together with the bookkeeping of its run.
 *
 * <ul>
 * <li>The first message of an unknown run decides: if the {@code users} table is not empty the run is REFUSED (the copied ids would
 * collide with accounts made here, and {@code user-events} for them would overwrite the usernames core and notification hold), and
 * every message of a refused run is skipped. Otherwise it is RUNNING.</li>
 * <li>Rows are inserted with their ids and {@code ON CONFLICT (id) DO NOTHING}, so a message delivered twice, or a run continued
 * after a restart, writes nothing twice. The links to successors arrive after all tokens, so the self reference is satisfied.</li>
 * <li>The end marker compares its counts with the tables, moves both id sequences past the highest copied id (rows inserted with
 * explicit ids do not advance them, and the next registration would get id 1), and marks the run DONE or MISMATCH.</li>
 * <li>Nothing is published to {@code user-events}: core and notification already know these users.</li>
 * </ul>
 */
@Service
public class IdentityImporter {

	private static final Logger log = LoggerFactory.getLogger(IdentityImporter.class);

	public static final String RUNNING = "RUNNING";
	public static final String DONE = "DONE";
	public static final String REFUSED = "REFUSED";
	public static final String MISMATCH = "MISMATCH";

	private final JdbcTemplate jdbc;

	public IdentityImporter(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	@Transactional
	public void onUser(IdentityImportedUser user) {
		if (!accept(user.runId())) {
			return;
		}
		jdbc.update("INSERT INTO users (id, username, email, password_hash, role, created_at) VALUES (?, ?, ?, ?, ?, ?)"
				+ " ON CONFLICT (id) DO NOTHING", user.id(), user.username(), user.email(), user.passwordHash(), user.role(),
				timestamp(user.createdAtMicros()));
	}

	@Transactional
	public void onToken(IdentityImportedToken token) {
		if (!accept(token.runId())) {
			return;
		}
		jdbc.update("INSERT INTO refresh_tokens (id, user_id, nonce, expires_at, revoked, created_at, rotated_at)"
				+ " VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (id) DO NOTHING", token.id(), token.userId(), token.nonce(),
				timestamp(token.expiresAtMicros()), token.revoked(), timestamp(token.createdAtMicros()),
				token.rotatedAtMicros() == null ? null : timestamp(token.rotatedAtMicros()));
	}

	@Transactional
	public void onLink(IdentityImportedLink link) {
		if (!accept(link.runId())) {
			return;
		}
		int updated = jdbc.update("UPDATE refresh_tokens SET replaced_by_id = ? WHERE id = ?", link.replacedById(), link.tokenId());
		if (updated != 1) {
			// the token itself did not arrive: failing sends the message through the retries to the dead-letter topic, and the
			// end marker then finds fewer links than were sent
			throw new IllegalStateException("link " + link.tokenId() + " -> " + link.replacedById() + " names a token that is not here (run "
					+ link.runId() + ")");
		}
	}

	@Transactional
	public void onEnd(IdentityImportEnd end) {
		if (!accept(end.runId())) {
			return;
		}
		long users = count("SELECT count(*) FROM users");
		long tokens = count("SELECT count(*) FROM refresh_tokens");
		long links = count("SELECT count(*) FROM refresh_tokens WHERE replaced_by_id IS NOT NULL");

		// Rows with explicit ids leave the identity sequences where they were: move them past the highest id, so the next
		// registration and the next refresh token get a new id.
		moveSequencePastMax("users");
		moveSequencePastMax("refresh_tokens");

		String detail = null;
		if (users != end.users() || tokens != end.tokens() || links != end.links()) {
			detail = "sent users/tokens/links " + end.users() + "/" + end.tokens() + "/" + end.links() + ", found " + users + "/" + tokens + "/" + links;
		}
		jdbc.update("UPDATE identity_import_runs SET state = ?, finished_at = now(), expected_users = ?, expected_tokens = ?,"
				+ " expected_links = ?, actual_users = ?, actual_tokens = ?, actual_links = ?, detail = ? WHERE run_id = ?",
				detail == null ? DONE : MISMATCH, end.users(), end.tokens(), end.links(), users, tokens, links, detail, end.runId());
		if (detail == null) {
			log.info("Import run {} done: {} users, {} refresh tokens, {} links", end.runId(), users, tokens, links);
		}
		else {
			log.error("Import run {} does not add up: {}", end.runId(), detail);
		}
	}

	/** The newest runs first, for the management endpoint. */
	@Transactional(readOnly = true)
	public List<Map<String, Object>> recentRuns(int limit) {
		return jdbc.queryForList("SELECT run_id AS \"runId\", state, started_at AS \"startedAt\", finished_at AS \"finishedAt\","
				+ " expected_users AS \"expectedUsers\", expected_tokens AS \"expectedTokens\", expected_links AS \"expectedLinks\","
				+ " actual_users AS \"actualUsers\", actual_tokens AS \"actualTokens\", actual_links AS \"actualLinks\", detail"
				+ " FROM identity_import_runs ORDER BY started_at DESC, run_id LIMIT ?", limit);
	}

	/** True when messages of this run are to be applied: the run is RUNNING (it is registered here on its first message). */
	private boolean accept(String runId) {
		List<String> state = jdbc.queryForList("SELECT state FROM identity_import_runs WHERE run_id = ?", String.class, runId);
		if (!state.isEmpty()) {
			return RUNNING.equals(state.get(0));
		}
		boolean empty = count("SELECT count(*) FROM (SELECT 1 FROM users LIMIT 1) first_user") == 0;
		if (empty) {
			jdbc.update("INSERT INTO identity_import_runs (run_id, state) VALUES (?, ?)", runId, RUNNING);
			log.info("Import run {} accepted", runId);
		}
		else {
			jdbc.update("INSERT INTO identity_import_runs (run_id, state, finished_at, detail) VALUES (?, ?, now(), ?)", runId, REFUSED,
					"the users table was not empty when the run started");
			log.error("Import run {} refused: the users table is not empty, nothing of it is written", runId);
		}
		return empty;
	}

	private long count(String sql) {
		Long value = jdbc.queryForObject(sql, Long.class);
		return value == null ? 0 : value;
	}

	private void moveSequencePastMax(String table) {
		jdbc.queryForObject("SELECT setval(pg_get_serial_sequence('" + table + "', 'id'), GREATEST((SELECT COALESCE(MAX(id), 0) FROM " + table
				+ ") + 1, 1), false)", Long.class);
	}

	private static Timestamp timestamp(long epochMicros) {
		return Timestamp.from(Instant.ofEpochSecond(Math.floorDiv(epochMicros, 1_000_000L), Math.floorMod(epochMicros, 1_000_000L) * 1000));
	}

}
