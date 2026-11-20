package com.instaklon.notificationservice;

import com.instaklon.events.Topics;
import com.instaklon.events.user.UserEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Step 2 of ADR-0013: keeps a copy of (user id, username) from the compacted user-events topic. Each message is the
 * current state of one user, so the write is an upsert and the last message wins: with one partition and key = user id
 * the order per user is the topic's order. A repeated message changes nothing. Nothing reads the table yet.
 */
@Component
public class UserEventConsumer {

	private final JdbcTemplate jdbc;

	public UserEventConsumer(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	@KafkaListener(topics = Topics.USER_EVENTS, groupId = "notification-service")
	public void onUserEvent(UserEvent event) {
		jdbc.update("INSERT INTO user_names (user_id, username, updated_at) VALUES (?, ?, now())"
				+ " ON CONFLICT (user_id) DO UPDATE SET username = EXCLUDED.username, updated_at = now()",
				event.userId(), event.username());
	}

}
