package com.instaklon;

import com.instaklon.events.notification.NotificationEvent;
import com.instaklon.events.notification.NotificationType;
import com.instaklon.notification.NotificationConsumer;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.RegisterRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Half of the contract of ADR-0013 step 1: this consumer and notification-service's consume the same topic and must end
 * with the same rows. The sequence and the expected rows below are the same as in notification-service's
 * NotificationConsumerTest (theContractSequenceEndsWithTheExpectedRows); change both together.
 */
class NotificationConsumerContractTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	NotificationConsumer consumer;

	@Autowired
	JdbcTemplate jdbc;

	private long register(String name) {
		return restTemplate.postForEntity("/api/auth/register", new RegisterRequest(name, name + "@example.com", "password123"),
				AuthResponse.class).getBody().userId();
	}

	@Test
	void theContractSequenceEndsWithTheExpectedRows() {
		long recipient = register("contract_recipient");
		long actor = register("contract_actor");
		long post = jdbc.queryForObject("INSERT INTO posts (user_id, caption) VALUES (?, 'c') RETURNING id", Long.class, recipient);
		UUID like = UUID.fromString("00000000-0000-0000-0000-000000000001");
		UUID likeAgain = UUID.fromString("00000000-0000-0000-0000-000000000002");
		UUID comment = UUID.fromString("00000000-0000-0000-0000-000000000003");
		UUID rejected = UUID.fromString("00000000-0000-0000-0000-000000000004");

		consumer.onNotificationEvent(new NotificationEvent(NotificationType.LIKE, recipient, actor, post, like));
		consumer.onNotificationEvent(new NotificationEvent(NotificationType.LIKE, recipient, actor, post, likeAgain));
		consumer.onNotificationEvent(new NotificationEvent(NotificationType.COMMENT, recipient, actor, post, comment));
		consumer.onNotificationEvent(new NotificationEvent(NotificationType.COMMENT, recipient, actor, post, comment));
		consumer.onNotificationEvent(new NotificationEvent(NotificationType.POST_REJECTED, recipient, null, post, rejected));
		consumer.onNotificationEvent(new NotificationEvent(NotificationType.FOLLOW_ACCEPTED, recipient, actor, null, null));

		assertThat(jdbc.queryForList("SELECT type || '|' || coalesce(actor_user_id::text, '-') || '|' || coalesce(post_id::text, '-')"
				+ " || '|' || coalesce(event_id::text, '-') FROM notifications WHERE recipient_user_id = ? ORDER BY id",
				String.class, recipient)).containsExactly(
						"LIKE|" + actor + "|" + post + "|" + like,
						"COMMENT|" + actor + "|" + post + "|" + comment,
						"POST_REJECTED|-|" + post + "|" + rejected,
						"FOLLOW_ACCEPTED|" + actor + "|-|-");
	}

}
