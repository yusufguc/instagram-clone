package com.instaklon.identitymove;

import com.instaklon.events.Topics;
import com.instaklon.events.identity.IdentityImportEnd;
import com.instaklon.events.identity.IdentityImportedLink;
import com.instaklon.events.identity.IdentityImportedToken;
import com.instaklon.events.identity.IdentityImportedUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Step 4 of ADR-0017: copies the accounts and refresh tokens to identity-service through the {@code identity-imports} topic.
 * One run, all with the same run id, in this order: every account with credentials by id, every refresh token by id without
 * its successor link, the links, then an end marker with the counts. The links come last because a token points at a later
 * row, which must exist first.
 *
 * Refuses unless the auth freeze is on, so no token rotates and no account appears during the copy. Sends straight to Kafka and
 * waits for the acknowledgements (not through the outbox, which would keep the password hashes in a table); the call returns
 * the counts only when Kafka has every message. The three reads share one snapshot.
 */
@Component
public class IdentityExporter {

	private static final Logger log = LoggerFactory.getLogger(IdentityExporter.class);

	private static final int FETCH_SIZE = 500;
	private static final int MAX_IN_FLIGHT = 1000;
	private static final long ACK_TIMEOUT_SECONDS = 30;

	// Only accounts with credentials: a row the monolith learned from user-events has no password hash.
	private static final String CREDENTIAL_USERS = "SELECT id FROM users WHERE password_hash IS NOT NULL";

	/** What a finished export sent. */
	public record Result(String runId, String topic, long users, long tokens, long links) {
	}

	public static class NotFrozenException extends RuntimeException {
		public NotFrozenException() {
			super("the auth freeze is off: freeze first, so no token rotates during the copy");
		}
	}

	public static class AlreadyRunningException extends RuntimeException {
		public AlreadyRunningException() {
			super("an export is already running");
		}
	}

	public static class ExportFailedException extends RuntimeException {
		public ExportFailedException(String message, Throwable cause) {
			super(message, cause);
		}
	}

	private final AuthFreeze freeze;
	private final JdbcTemplate jdbc;
	private final KafkaTemplate<String, Object> kafka;
	private final TransactionTemplate snapshot;
	private volatile Result last;

	public IdentityExporter(AuthFreeze freeze, JdbcTemplate jdbc, KafkaTemplate<String, Object> kafka,
			PlatformTransactionManager transactions) {
		this.freeze = freeze;
		this.jdbc = jdbc;
		this.kafka = kafka;
		this.snapshot = new TransactionTemplate(transactions);
		this.snapshot.setReadOnly(true);
		this.snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
	}

	/** The result of the last export that finished since this process started, or null. */
	public Result last() {
		return last;
	}

	public Result export() {
		if (!freeze.isFrozen()) {
			throw new NotFrozenException();
		}
		if (!freeze.beginExport()) {
			throw new AlreadyRunningException();
		}
		try {
			String runId = UUID.randomUUID().toString();
			Sender sender = new Sender(runId);
			long[] counts = snapshot.execute(status -> {
				long users = sendUsers(sender);
				long tokens = sendTokens(sender);
				long links = sendLinks(sender);
				return new long[] { users, tokens, links };
			});
			sender.send(new IdentityImportEnd(runId, counts[0], counts[1], counts[2]));
			sender.drain();
			Result result = new Result(runId, Topics.IDENTITY_IMPORTS, counts[0], counts[1], counts[2]);
			last = result;
			log.info("Exported to identity-imports: run {}, {} users, {} refresh tokens, {} links", runId, counts[0], counts[1], counts[2]);
			return result;
		}
		finally {
			freeze.endExport();
		}
	}

	private long sendUsers(Sender sender) {
		long[] n = { 0 };
		query("SELECT id, username, email, password_hash, role, created_at FROM users WHERE password_hash IS NOT NULL ORDER BY id",
				rs -> {
					sender.send(new IdentityImportedUser(sender.runId, rs.getLong("id"), rs.getString("username"), rs.getString("email"),
							rs.getString("password_hash"), rs.getString("role"), micros(rs, "created_at")));
					n[0]++;
				});
		return n[0];
	}

	private long sendTokens(Sender sender) {
		long[] n = { 0 };
		query("SELECT id, user_id, nonce, expires_at, revoked, created_at, rotated_at FROM refresh_tokens WHERE user_id IN ("
				+ CREDENTIAL_USERS + ") ORDER BY id", rs -> {
					Long rotated = rs.getTimestamp("rotated_at") == null ? null : micros(rs, "rotated_at");
					sender.send(new IdentityImportedToken(sender.runId, rs.getLong("id"), rs.getLong("user_id"), rs.getString("nonce"),
							micros(rs, "expires_at"), rs.getBoolean("revoked"), micros(rs, "created_at"), rotated));
					n[0]++;
				});
		return n[0];
	}

	private long sendLinks(Sender sender) {
		long[] n = { 0 };
		query("SELECT id, replaced_by_id FROM refresh_tokens WHERE replaced_by_id IS NOT NULL AND user_id IN ("
				+ CREDENTIAL_USERS + ") ORDER BY id", rs -> {
					sender.send(new IdentityImportedLink(sender.runId, rs.getLong("id"), rs.getLong("replaced_by_id")));
					n[0]++;
				});
		return n[0];
	}

	private interface Row {
		void accept(ResultSet rs) throws SQLException;
	}

	private void query(String sql, Row row) {
		jdbc.query(con -> {
			var statement = con.prepareStatement(sql);
			statement.setFetchSize(FETCH_SIZE);
			return statement;
		}, rs -> {
			row.accept(rs);
		});
	}

	/** Epoch microseconds, the precision Postgres keeps. */
	private static long micros(ResultSet rs, String column) throws SQLException {
		Instant instant = rs.getTimestamp(column).toInstant();
		return Math.addExact(Math.multiplyExact(instant.getEpochSecond(), 1_000_000L), instant.getNano() / 1000);
	}

	/** Sends to the topic and holds on to the acknowledgements: at most MAX_IN_FLIGHT unacknowledged at a time. */
	private final class Sender {

		final String runId;
		private final List<CompletableFuture<?>> pending = new ArrayList<>();

		Sender(String runId) {
			this.runId = runId;
		}

		void send(Object event) {
			pending.add(kafka.send(Topics.IDENTITY_IMPORTS, runId, event));
			if (pending.size() >= MAX_IN_FLIGHT) {
				drain();
			}
		}

		void drain() {
			try {
				CompletableFuture.allOf(pending.toArray(CompletableFuture[]::new)).get(ACK_TIMEOUT_SECONDS, TimeUnit.SECONDS);
				pending.clear();
			}
			catch (ExecutionException | TimeoutException e) {
				throw new ExportFailedException("Kafka did not acknowledge the export (run " + runId + "): " + e.getMessage(), e);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new ExportFailedException("interrupted while waiting for Kafka (run " + runId + ")", e);
			}
		}

	}

}
