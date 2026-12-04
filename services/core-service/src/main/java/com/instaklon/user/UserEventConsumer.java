package com.instaklon.user;

import com.instaklon.events.Topics;
import com.instaklon.events.user.UserEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Step 3 of ADR-0017: the social side learns its users from the compacted user-events topic. Each message is the current
 * state of one user, so the write is an upsert by id: a missing row is inserted (public, created now, because
 * the event carries no date), an existing row only gets the username. Privacy of an existing row is never touched, and a message
 * delivered twice changes nothing.
 *
 * Its own consumer group, read from the earliest offset (the application's default), so a new group rebuilds the copy from
 * the whole compacted topic. Failures use the shared policy of libs/outbox, as the other consumers here: an unreadable
 * message goes to {@code user-events.DLT} at once, a write that fails for another reason is retried with a back-off and then
 * dead-lettered, so one bad message never stops the topic. A write that fails because the database cannot be reached is
 * retried without limit instead and never dead-lettered: a user who registers while the database blinks must still arrive
 * (the partition waits, which is intended).
 */
@Component
public class UserEventConsumer {

	static final String GROUP_ID = "instaklon-core-users";

	private final JdbcTemplate jdbc;

	public UserEventConsumer(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	@KafkaListener(topics = Topics.USER_EVENTS, groupId = GROUP_ID)
	public void onUserEvent(UserEvent event) {
		// The WHERE leaves an unchanged row alone (no new row version, no write for a repeated message).
		jdbc.update("INSERT INTO users (id, username, is_private, created_at) VALUES (?, ?, false, now())"
				+ " ON CONFLICT (id) DO UPDATE SET username = EXCLUDED.username WHERE users.username <> EXCLUDED.username",
				event.userId(), event.username());
	}

}
