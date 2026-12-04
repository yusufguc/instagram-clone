package com.instaklon;

import com.instaklon.events.Topics;
import com.instaklon.events.moderation.ModerationVerdict;
import com.instaklon.events.moderation.PostModeratedEvent;
import com.instaklon.support.TestAccounts;
import com.instaklon.support.TestAccountsConfiguration;
import com.instaklon.support.TestIdentity;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * One Postgres, Kafka and Redis for the whole test run, and one Spring context for every subclass with the same
 * configuration, instead of three containers and a context per class. The containers live until the JVM exits
 * (Ryuk removes them), so tests share one database: each must make its own users and never assume it is empty.
 */
// The sweeper and the trending reconciler are run by hand in their tests; on their own schedule they could touch
// another test's posts or ranking mid-run.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = { "app.moderation.sweep-interval=PT1H",
		"app.trending.reconcile-initial-delay=PT1H", "app.trending.reconcile-interval=PT1H",
		// Spans are created and propagated as in production, but nothing is sent to a collector.
		"management.tracing.export.otlp.enabled=false",
		// Actuator runs on a management port of its own in production; here a random one, so contexts never collide.
		"management.server.port=0" })
@AutoConfigureTestRestTemplate
@ActiveProfiles("test")
@Import(TestAccountsConfiguration.class)
abstract class IntegrationTestBase {

	@ServiceConnection
	static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

	@ServiceConnection
	static final KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.0"));

	@ServiceConnection("redis")
	static final GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
			.withExposedPorts(6379);

	/** Plays media-service (ADR-0014): the feed's image addresses come from it over gRPC, and here it answers on a random port. */
	static final FakeMediaServer media = new FakeMediaServer();

	static final int MEDIA_PORT;

	static {
		postgres.start();
		kafka.start();
		redis.start();
		try {
			MEDIA_PORT = media.start();
		}
		catch (java.io.IOException e) {
			throw new IllegalStateException("could not start the fake media-service", e);
		}
	}

	@DynamicPropertySource
	static void fakeServices(DynamicPropertyRegistry registry) {
		registry.add("app.media.grpc-target", () -> "127.0.0.1:" + MEDIA_PORT);
		// Plays identity-service: the application verifies tokens against this test-only key set (TestIdentity).
		registry.add("app.auth.jwks-uri", TestIdentity::jwksUri);
	}

	/** Accounts as core now learns them: a user row from a user-events message and a token signed by the test identity key. */
	@Autowired
	protected TestAccounts accounts;

	/**
	 * The body of POST /api/posts: a fresh media key, as POST /api/media would have returned it. The fake media-service
	 * says the caller owns every key (unless a test tells it otherwise).
	 */
	protected static com.instaklon.post.dto.CreatePostRequest newPost(String caption) {
		return new com.instaklon.post.dto.CreatePostRequest("posts/" + java.util.UUID.randomUUID() + ".png", caption);
	}

	@Autowired
	private StringRedisTemplate redisTemplate;

	@Autowired
	private KafkaTemplate<String, Object> verdictTemplate;

	/**
	 * Plays moderation-service: the monolith no longer decides on uploaded posts itself, so tests that need an
	 * uploaded post to be PUBLISHED deliver the verdict the way the real service does, as a post-moderated message.
	 */
	protected void deliverVerdict(Long postId, ModerationVerdict verdict) {
		try {
			verdictTemplate.send(Topics.POST_MODERATED, postId.toString(), new PostModeratedEvent(postId, verdict, 0.01)).get();
		}
		catch (Exception e) {
			throw new IllegalStateException("could not deliver the verdict for post " + postId, e);
		}
	}

	// Discover ranks every post in the database, so likes left by other tests would crowd out this test's posts.
	@BeforeEach
	void resetTrending() {
		redisTemplate.delete("trending:posts");
	}

}
