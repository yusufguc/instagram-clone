package com.instaklon.notificationservice.api;

import com.instaklon.events.notification.NotificationType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * The reads and the two "mark read" writes core-service used to do (ADR-0013, step 3). The actor's username is joined
 * from this service's own copy at read time, so a username that arrives late or changes needs no rewriting; a user
 * without a copy yet simply has no name in the answer.
 */
@Service
public class NotificationService {

	static final int MAX_LIMIT = 100;

	private final JdbcTemplate jdbc;

	public NotificationService(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** Newest first by id; {@code before} is an exclusive cursor, and a limit outside 1..100 is pulled to the nearest bound. */
	public List<NotificationResponse> list(long userId, int limit, Long before) {
		return jdbc.query("SELECT n.id, n.type, n.actor_user_id, u.username, n.post_id, n.read, n.created_at"
				+ " FROM notifications n LEFT JOIN user_names u ON u.user_id = n.actor_user_id"
				+ " WHERE n.recipient_user_id = ? AND n.id < ? ORDER BY n.id DESC LIMIT ?",
				(rs, row) -> new NotificationResponse(rs.getLong("id"), NotificationType.valueOf(rs.getString("type")),
						rs.getObject("actor_user_id", Long.class), rs.getString("username"), rs.getObject("post_id", Long.class),
						rs.getBoolean("read"), rs.getObject("created_at", java.time.OffsetDateTime.class).toInstant()),
				userId, before == null ? Long.MAX_VALUE : before, Math.max(1, Math.min(limit, MAX_LIMIT)));
	}

	public UnreadCountResponse countUnread(long userId) {
		return new UnreadCountResponse(jdbc.queryForObject(
				"SELECT count(*) FROM notifications WHERE recipient_user_id = ? AND NOT read", Long.class, userId));
	}

	public void markAllRead(long userId) {
		jdbc.update("UPDATE notifications SET read = true WHERE recipient_user_id = ? AND NOT read", userId);
	}

	public void markRead(long id, long userId) {
		List<Long> owners = jdbc.queryForList("SELECT recipient_user_id FROM notifications WHERE id = ?", Long.class, id);
		if (owners.isEmpty()) {
			throw new NotificationNotFoundException("notification not found: " + id);
		}
		if (owners.get(0) != userId) {
			throw new NotificationForbiddenException("not your notification: " + id);
		}
		jdbc.update("UPDATE notifications SET read = true WHERE id = ?", id);
	}

}
