package com.instaklon.notificationservice;

import com.instaklon.events.Topics;
import com.instaklon.events.user.UserEvent;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class UserEventConsumerTest extends ServiceTestBase {

	private static final AtomicLong IDS = new AtomicLong(50_000);

	@Autowired
	KafkaTemplate<String, Object> kafkaTemplate;

	@Autowired
	JdbcTemplate jdbc;

	private void send(UserEvent event) throws Exception {
		kafkaTemplate.send(Topics.USER_EVENTS, String.valueOf(event.userId()), event).get();
	}

	private List<String> namesOf(long userId) {
		return jdbc.queryForList("SELECT username FROM user_names WHERE user_id = ?", String.class, userId);
	}

	/** One partition and a shared consumer: once the marker user is stored, everything sent before it has been handled. */
	private void awaitMarker() throws Exception {
		long marker = IDS.incrementAndGet();
		send(new UserEvent(marker, "marker"));
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(namesOf(marker)).containsExactly("marker"));
	}

	@Test
	void anEventCreatesARow() throws Exception {
		long id = IDS.incrementAndGet();
		send(new UserEvent(id, "ayse"));
		awaitMarker();

		assertThat(namesOf(id)).containsExactly("ayse");
		assertThat(jdbc.queryForObject("SELECT updated_at IS NOT NULL FROM user_names WHERE user_id = ?", Boolean.class, id)).isTrue();
	}

	@Test
	void theSameEventTwiceIsOneRow() throws Exception {
		long id = IDS.incrementAndGet();
		send(new UserEvent(id, "ayse"));
		send(new UserEvent(id, "ayse"));
		awaitMarker();

		assertThat(namesOf(id)).containsExactly("ayse");
	}

	@Test
	void aLaterEventForTheSameUserOverwritesTheUsername() throws Exception {
		long id = IDS.incrementAndGet();
		send(new UserEvent(id, "ayse"));
		send(new UserEvent(id, "ayse_new"));
		awaitMarker();

		assertThat(namesOf(id)).containsExactly("ayse_new");
	}

	@Test
	void differentUsersAreIndependent() throws Exception {
		long a = IDS.incrementAndGet();
		long b = IDS.incrementAndGet();
		send(new UserEvent(a, "ayse"));
		send(new UserEvent(b, "mehmet"));
		send(new UserEvent(a, "ayse2"));
		awaitMarker();

		assertThat(namesOf(a)).containsExactly("ayse2");
		assertThat(namesOf(b)).containsExactly("mehmet");
	}

}
