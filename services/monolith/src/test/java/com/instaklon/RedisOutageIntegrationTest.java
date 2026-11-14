package com.instaklon;

import com.instaklon.engagement.LikeRepository;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostStatus;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.user.dto.AuthResponse;
import com.instaklon.user.dto.LoginRequest;
import com.instaklon.user.dto.RegisterRequest;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;

import static org.awaitility.Awaitility.await;

/**
 * Redis only speeds things up (the Discover ranking and a short user cache); the data lives in Postgres. So when
 * Redis is gone the API must keep working, with a Discover that may be empty, instead of failing every request.
 * This class has a Redis of its own, because the test stops it for good; Postgres and Kafka are the shared ones.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = { "app.moderation.sweep-interval=PT1H", "app.trending.reconcile-initial-delay=PT1H",
		"app.ratelimit.login-failures=1000000", "app.ratelimit.login-failures-per-ip=1000000", "app.ratelimit.register-per-ip=1000000" })
@AutoConfigureTestRestTemplate
@ActiveProfiles("test")
class RedisOutageIntegrationTest {

	@ServiceConnection("redis")
	static final GenericContainer<?> ownRedis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
			.withExposedPorts(6379);

	static {
		ownRedis.start();
	}

	@DynamicPropertySource
	static void sharedInfrastructure(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", IntegrationTestBase.postgres::getJdbcUrl);
		registry.add("spring.datasource.username", IntegrationTestBase.postgres::getUsername);
		registry.add("spring.datasource.password", IntegrationTestBase.postgres::getPassword);
		registry.add("spring.kafka.bootstrap-servers", IntegrationTestBase.kafka::getBootstrapServers);
	}

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	PostRepository postRepository;

	@Autowired
	org.springframework.kafka.core.KafkaTemplate<String, Object> kafkaTemplate;

	@Autowired
	LikeRepository likeRepository;

	@Autowired
	com.instaklon.user.UserRepository userRepository;

	private AuthResponse register(String username) {
		return restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest(username, username + "@example.com", "password123"), AuthResponse.class).getBody();
	}

	private HttpEntity<Void> as(AuthResponse who) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(who.accessToken());
		return new HttpEntity<>(headers);
	}

	private HttpStatusCode status(HttpMethod method, String path, AuthResponse who) {
		return restTemplate.exchange(path, method, as(who), String.class).getStatusCode();
	}

	private Long publishedPost(AuthResponse author) throws IOException {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(author.accessToken());
		headers.setContentType(MediaType.MULTIPART_FORM_DATA);
		ByteArrayOutputStream png = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB), "png", png);
		MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
		body.add("caption", "outage test");
		body.add("image", new ByteArrayResource(png.toByteArray()) {
			@Override
			public String getFilename() {
				return "t.png";
			}
		});
		Long id = restTemplate.exchange("/api/posts", HttpMethod.POST, new HttpEntity<>(body, headers), PostResponse.class)
				.getBody().id();
		kafkaTemplate.send(com.instaklon.events.Topics.POST_MODERATED, id.toString(),
				new com.instaklon.events.moderation.PostModeratedEvent(id, com.instaklon.events.moderation.ModerationVerdict.SAFE, 0.01));
		await().atMost(Duration.ofSeconds(15)).until(
				() -> postRepository.findById(id).orElseThrow().getStatus() == PostStatus.PUBLISHED);
		return id;
	}

	@Test
	void theApiKeepsWorkingWhileRedisIsDown() throws IOException {
		AuthResponse author = register("ro_author");
		AuthResponse fan = register("ro_fan");
		Long post = publishedPost(author);
		// with Redis up, the fan's lookup is cached and the post can be liked
		SoftAssertions healthy = new SoftAssertions();
		healthy.assertThat(status(HttpMethod.POST, "/api/posts/" + post + "/like", fan).is2xxSuccessful()).as("like while Redis is up").isTrue();
		healthy.assertThat(status(HttpMethod.DELETE, "/api/posts/" + post + "/like", fan).is2xxSuccessful()).as("unlike while Redis is up").isTrue();
		healthy.assertAll();

		String adminEmail = "ro_admin@example.com";
		register("ro_admin");
		com.instaklon.user.User adminUser = userRepository.findByEmail(adminEmail).orElseThrow();
		adminUser.setRole(com.instaklon.user.Role.ADMIN);
		userRepository.save(adminUser);
		AuthResponse admin = restTemplate.postForEntity("/api/auth/login",
				new LoginRequest(adminEmail, "password123"), AuthResponse.class).getBody();

		ownRedis.stop();
		AuthResponse newcomer = register("ro_newcomer"); // never cached; registering does not need Redis

		SoftAssertions outage = new SoftAssertions();
		outage.assertThat(status(HttpMethod.GET, "/api/posts/" + post, fan).value()).as("read a post, user cached before the outage").isEqualTo(200);
		outage.assertThat(status(HttpMethod.GET, "/api/posts/" + post, newcomer).value()).as("read a post, user never cached").isEqualTo(200);
		outage.assertThat(status(HttpMethod.GET, "/api/feed", fan).value()).as("feed").isEqualTo(200);
		outage.assertThat(status(HttpMethod.GET, "/api/discover", fan).value()).as("discover (may be empty)").isEqualTo(200);
		outage.assertThat(status(HttpMethod.POST, "/api/posts/" + post + "/like", fan).value()).as("like").isEqualTo(200);
		outage.assertThat(likeRepository.findByPostIdAndUserId(post, fan.userId())).as("the like is stored in Postgres").isPresent();
		outage.assertThat(status(HttpMethod.DELETE, "/api/posts/" + post + "/like", fan).value()).as("unlike").isEqualTo(200);
		outage.assertThat(restTemplate.getForEntity("/actuator/health/readiness", String.class).getStatusCode().value())
				.as("still ready: the API works without Redis, so the instance must stay in rotation").isEqualTo(200);
		outage.assertThat(restTemplate.getForEntity("/actuator/health/liveness", String.class).getStatusCode().value())
				.as("alive").isEqualTo(200);
		outage.assertThat(restTemplate.getForEntity("/actuator/health", String.class).getStatusCode().value())
				.as("the overall health shows operators that Redis is down").isEqualTo(503);
		String metrics = restTemplate.exchange("/actuator/prometheus", HttpMethod.GET, as(admin), String.class).getBody();
		java.util.regex.Matcher failures = java.util.regex.Pattern
				.compile("^instaklon_redis_failures_total(\\{[^}]*\\})? (\\S+)$", java.util.regex.Pattern.MULTILINE).matcher(metrics);
		outage.assertThat(failures.find() ? Double.parseDouble(failures.group(2)) : -1).as("failed Redis calls are counted").isGreaterThan(0.0);
		outage.assertThat(restTemplate.postForEntity("/api/auth/login", new LoginRequest("ro_fan@example.com", "password123"),
				String.class).getStatusCode().value()).as("sign in").isEqualTo(200);
		outage.assertAll();
	}

}
