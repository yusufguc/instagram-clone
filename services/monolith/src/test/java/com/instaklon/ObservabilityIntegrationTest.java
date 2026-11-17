package com.instaklon;

import com.instaklon.events.Topics;
import com.instaklon.events.moderation.ModerationVerdict;
import com.instaklon.events.moderation.PostModeratedEvent;
import com.instaklon.outbox.OutboxEvent;
import com.instaklon.outbox.OutboxRelay;
import com.instaklon.outbox.OutboxRepository;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import com.instaklon.user.Role;
import com.instaklon.user.User;
import com.instaklon.user.UserRepository;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.LoginRequest;
import com.instaklon.user.dto.RegisterRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;

import java.io.IOException;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * What an operator needs: probes that say whether the app is alive and ready and metrics that say how busy it is, all
 * on the management port (not routed, so the public port serves none of it), including the numbers that show this system's own
 * trouble spots: events stuck in the outbox and posts stuck waiting for moderation.
 */
class ObservabilityIntegrationTest extends IntegrationTestBase {

	@Autowired
	KafkaTemplate<String, Object> kafkaTemplate;

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	UserRepository userRepository;

	@Autowired
	PostRepository postRepository;

	@Autowired
	OutboxRepository outboxRepository;

	@Autowired
	OutboxRelay outboxRelay;

	private AuthResponse register(String name) {
		return restTemplate.postForEntity("/api/auth/register", new RegisterRequest(name, name + "@example.com", "password123"),
				AuthResponse.class).getBody();
	}

	private String adminToken(String name) {
		register(name);
		User user = userRepository.findByEmail(name + "@example.com").orElseThrow();
		user.setRole(Role.ADMIN);
		userRepository.save(user);
		return restTemplate.postForEntity("/api/auth/login", new LoginRequest(name + "@example.com", "password123"),
				AuthResponse.class).getBody().accessToken();
	}

	private int status(String path, String token) {
		HttpHeaders headers = new HttpHeaders();
		if (token != null) {
			headers.setBearerAuth(token);
		}
		return restTemplate.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class).getStatusCode().value();
	}

	@LocalManagementPort
	int managementPort;

	private String management(String path) {
		return "http://localhost:" + managementPort + path;
	}

	private String scrape() {
		return restTemplate.getForObject(management("/actuator/prometheus"), String.class);
	}

	/** The value of a metric line (the first one with that name), or null when it is not there. */
	private static Double metric(String scraped, String name) {
		Matcher m = Pattern.compile("^" + Pattern.quote(name) + "(\\{[^}]*\\})? (\\S+)$", Pattern.MULTILINE).matcher(scraped);
		// A metric with tags is several lines (one per tag value, e.g. per verdict): the total is what is compared.
		Double total = null;
		while (m.find()) {
			total = (total == null ? 0.0 : total) + Double.parseDouble(m.group(2));
		}
		return total;
	}

	@Test
	void healthAndTheProbesAreOnTheManagementPortWithoutAToken() {
		assertThat(restTemplate.getForEntity(management("/actuator/health"), String.class).getStatusCode().value()).isEqualTo(200);
		assertThat(restTemplate.getForEntity(management("/actuator/health/liveness"), String.class).getStatusCode().value()).isEqualTo(200);
		assertThat(restTemplate.getForEntity(management("/actuator/health/readiness"), String.class).getStatusCode().value()).isEqualTo(200);
		assertThat(restTemplate.getForObject(management("/actuator/health"), String.class)).contains("\"status\":\"UP\"");
	}

	@Test
	void metricsAreOnTheManagementPortAndTheyAreNotOnThePublicOne() {
		String admin = adminToken("ob_admin");

		assertThat(scrape()).contains("jvm_memory_used_bytes").contains("http_server_requests_seconds");
		assertThat(restTemplate.getForEntity(management("/actuator/metrics"), String.class).getStatusCode().value()).isEqualTo(200);
		assertThat(status("/actuator/prometheus", null)).as("public port, not signed in").isEqualTo(401);
		assertThat(status("/actuator/prometheus", admin)).as("public port, even an admin").isEqualTo(404);
		assertThat(status("/actuator/health", null)).as("public port, health").isEqualTo(401);
	}

	@Test
	void theOutboxBacklogIsMeasured() {
				outboxRelay.stop();
		OutboxEvent stuck = null;
		try {
			Double before = metric(scrape(), "instaklon_outbox_unsent_events");
			assertThat(before).as("the metric exists").isNotNull();
			stuck = outboxRepository.save(OutboxEvent.builder().topic("notifications").eventKey("ob")
					.payloadType("notification").payload("{}").build());
			sleep(1100);

			String scraped = scrape();

			assertThat(metric(scraped, "instaklon_outbox_unsent_events")).isEqualTo(before + 1);
			assertThat(metric(scraped, "instaklon_outbox_oldest_unsent_age_seconds")).as("it has been waiting").isGreaterThanOrEqualTo(1.0);
		}
		finally {
			if (stuck != null) {
				outboxRepository.delete(stuck);
			}
			outboxRelay.start();
		}
	}

	@Test
	void postsWaitingForModerationAreMeasured() {
				AuthResponse author = register("ob_author");
		Double before = metric(scrape(), "instaklon_posts_pending_moderation");
		assertThat(before).as("the metric exists").isNotNull();

		postRepository.save(Post.builder().userId(author.userId()).caption("waiting").status(PostStatus.PENDING).build());

		assertThat(metric(scrape(), "instaklon_posts_pending_moderation")).isEqualTo(before + 1);
	}

	@Test
	void moderationVerdictsAreCounted() throws IOException {
				AuthResponse author = register("ob_author2");
		Double before = metric(scrape(), "instaklon_moderation_verdicts_total");

		Post waiting = postRepository.save(Post.builder().userId(author.userId()).caption("counted").status(PostStatus.PENDING).build());
		kafkaTemplate.send(Topics.POST_MODERATED, waiting.getId().toString(),
				new PostModeratedEvent(waiting.getId(), ModerationVerdict.SAFE, 0.01));

		await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
			Double after = metric(scrape(), "instaklon_moderation_verdicts_total");
			assertThat(after).isNotNull().isGreaterThan(before == null ? 0.0 : before);
		});
	}

	private static void sleep(long ms) {
		try {
			Thread.sleep(ms);
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

}
