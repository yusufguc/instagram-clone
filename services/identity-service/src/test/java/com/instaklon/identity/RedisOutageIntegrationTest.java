package com.instaklon.identity;

import com.instaklon.identity.auth.dto.AuthResponse;
import com.instaklon.identity.auth.dto.LoginRequest;
import com.instaklon.identity.auth.dto.RegisterRequest;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Redis only holds the sign-in limits; the accounts and sessions live in Postgres. So when Redis is gone the auth API
 * must keep working (without its limits) instead of failing every request, and the instance must stay in rotation.
 * This class has a Redis of its own, because the test stops it for good; Postgres and Kafka are the shared ones.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
		"app.ratelimit.login-failures=1000000", "app.ratelimit.login-failures-per-ip=1000000", "app.ratelimit.register-per-ip=1000000",
		"management.server.port=0" })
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
		registry.add("spring.datasource.url", IdentityIntegrationTestBase.postgres::getJdbcUrl);
		registry.add("spring.datasource.username", IdentityIntegrationTestBase.postgres::getUsername);
		registry.add("spring.datasource.password", IdentityIntegrationTestBase.postgres::getPassword);
		registry.add("spring.kafka.bootstrap-servers", IdentityIntegrationTestBase.kafka::getBootstrapServers);
	}

	@LocalManagementPort
	int managementPort;

	@Autowired
	TestRestTemplate restTemplate;

	private String management(String path) {
		return "http://localhost:" + managementPort + path;
	}

	private AuthResponse register(String username) {
		return restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest(username, username + "@example.com", "password123"), AuthResponse.class).getBody();
	}

	@Test
	void theAuthApiKeepsWorkingWhileRedisIsDown() {
		register("ro_before");
		// with Redis up a failed sign-in is counted and the right password still works
		SoftAssertions healthy = new SoftAssertions();
		healthy.assertThat(restTemplate.postForEntity("/api/auth/login", new LoginRequest("ro_before@example.com", "password123"),
				String.class).getStatusCode().value()).as("sign in while Redis is up").isEqualTo(200);
		healthy.assertAll();

		ownRedis.stop();
		AuthResponse newcomer = register("ro_newcomer"); // registering does not need Redis to answer

		HttpHeaders cookie = new HttpHeaders();
		cookie.add(HttpHeaders.COOKIE, "refresh_token=1.x");
		SoftAssertions outage = new SoftAssertions();
		outage.assertThat(newcomer.userId()).as("registered during the outage").isNotNull();
		outage.assertThat(restTemplate.postForEntity("/api/auth/login", new LoginRequest("ro_before@example.com", "password123"),
				String.class).getStatusCode().value()).as("sign in, registered before the outage").isEqualTo(200);
		outage.assertThat(restTemplate.postForEntity("/api/auth/login", new LoginRequest("ro_before@example.com", "wrong"),
				String.class).getStatusCode().value()).as("a wrong password is refused, not an error").isEqualTo(401);
		outage.assertThat(restTemplate.exchange("/api/auth/refresh", HttpMethod.POST, new HttpEntity<>(cookie), String.class)
				.getStatusCode().value()).as("an invalid refresh token is refused, not an error").isEqualTo(401);
		outage.assertThat(restTemplate.getForEntity("/.well-known/jwks.json", String.class).getStatusCode().value())
				.as("the key set").isEqualTo(200);
		outage.assertThat(restTemplate.getForEntity(management("/actuator/health/readiness"), String.class).getStatusCode().value())
				.as("still ready: the API works without Redis, so the instance must stay in rotation").isEqualTo(200);
		outage.assertThat(restTemplate.getForEntity(management("/actuator/health/liveness"), String.class).getStatusCode().value())
				.as("alive").isEqualTo(200);
		outage.assertThat(restTemplate.getForEntity(management("/actuator/health"), String.class).getStatusCode().value())
				.as("the overall health shows operators that Redis is down").isEqualTo(503);
		String metrics = restTemplate.getForObject(management("/actuator/prometheus"), String.class);
		java.util.regex.Matcher failures = java.util.regex.Pattern
				.compile("^instaklon_redis_failures_total(\\{[^}]*\\})? (\\S+)$", java.util.regex.Pattern.MULTILINE).matcher(metrics);
		outage.assertThat(failures.find() ? Double.parseDouble(failures.group(2)) : -1).as("failed Redis calls are counted").isGreaterThan(0.0);
		outage.assertAll();
	}

}
