package com.instaklon;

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
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * What an operator needs: probes that say whether the app is alive and ready (public, so a load balancer can ask),
 * and metrics that are not (they say how busy the system is), including the numbers that show this system's own
 * trouble spots: events stuck in the outbox and posts stuck waiting for moderation.
 */
class ObservabilityIntegrationTest extends IntegrationTestBase {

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

	private String scrape(String token) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(token);
		return restTemplate.exchange("/actuator/prometheus", HttpMethod.GET, new HttpEntity<>(headers), String.class).getBody();
	}

	/** The value of a metric line (the first one with that name), or null when it is not there. */
	private static Double metric(String scraped, String name) {
		Matcher m = Pattern.compile("^" + Pattern.quote(name) + "(\\{[^}]*\\})? (\\S+)$", Pattern.MULTILINE).matcher(scraped);
		return m.find() ? Double.valueOf(m.group(2)) : null;
	}

	@Test
	void healthAndTheProbesArePublic() {
		assertThat(status("/actuator/health", null)).isEqualTo(200);
		assertThat(status("/actuator/health/liveness", null)).isEqualTo(200);
		assertThat(status("/actuator/health/readiness", null)).isEqualTo(200);
		assertThat(restTemplate.getForObject("/actuator/health", String.class)).contains("\"status\":\"UP\"");
	}

	@Test
	void metricsAreForAdminsOnly() {
		AuthResponse plain = register("ob_plain");
		String admin = adminToken("ob_admin");

		assertThat(status("/actuator/prometheus", null)).as("not signed in").isEqualTo(401);
		assertThat(status("/actuator/prometheus", plain.accessToken())).as("a plain user").isEqualTo(403);
		assertThat(status("/actuator/metrics", plain.accessToken())).as("a plain user, metrics list").isEqualTo(403);
		assertThat(status("/actuator/prometheus", admin)).as("an admin").isEqualTo(200);
		assertThat(scrape(admin)).contains("jvm_memory_used_bytes").contains("http_server_requests_seconds");
	}

	@Test
	void theOutboxBacklogIsMeasured() {
		String admin = adminToken("ob_admin2");
		outboxRelay.stop();
		OutboxEvent stuck = null;
		try {
			Double before = metric(scrape(admin), "instaklon_outbox_unsent_events");
			assertThat(before).as("the metric exists").isNotNull();
			stuck = outboxRepository.save(OutboxEvent.builder().topic("notifications").eventKey("ob")
					.payloadType("com.instaklon.notification.event.NotificationEvent").payload("{}").build());
			sleep(1100);

			String scraped = scrape(admin);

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
		String admin = adminToken("ob_admin3");
		AuthResponse author = register("ob_author");
		Double before = metric(scrape(admin), "instaklon_posts_pending_moderation");
		assertThat(before).as("the metric exists").isNotNull();

		postRepository.save(Post.builder().userId(author.userId()).caption("waiting").status(PostStatus.PENDING).build());

		assertThat(metric(scrape(admin), "instaklon_posts_pending_moderation")).isEqualTo(before + 1);
	}

	@Test
	void moderationVerdictsAreCounted() throws IOException {
		String admin = adminToken("ob_admin4");
		AuthResponse author = register("ob_author2");
		Double before = metric(scrape(admin), "instaklon_moderation_verdicts_total");

		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(author.accessToken());
		headers.setContentType(MediaType.MULTIPART_FORM_DATA);
		ByteArrayOutputStream png = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB), "png", png);
		MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
		body.add("caption", "counted");
		body.add("image", new ByteArrayResource(png.toByteArray()) {
			@Override
			public String getFilename() {
				return "t.png";
			}
		});
		restTemplate.exchange("/api/posts", HttpMethod.POST, new HttpEntity<>(body, headers), String.class);

		await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
			Double after = metric(scrape(admin), "instaklon_moderation_verdicts_total");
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
