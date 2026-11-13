package com.instaklon;

import com.instaklon.user.dto.LoginRequest;
import com.instaklon.user.dto.RegisterRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Nothing stops a script from trying passwords for an account, or from creating accounts without end. Failed
 * sign-ins are counted per address and email and the account is locked for a while after a few; registrations are
 * counted per address. This class has its own limits (low) and its own Redis key prefix; the rest of the tests run
 * with limits too high to matter, since they all come from one address.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
		"app.moderation.sweep-interval=PT1H", "app.trending.reconcile-initial-delay=PT1H", "app.trending.reconcile-interval=PT1H",
		"app.ratelimit.key-prefix=rl-itest", "app.ratelimit.login-failures=3", "app.ratelimit.login-failures-per-ip=6",
		"app.ratelimit.register-per-ip=3" })
class AuthRateLimitIntegrationTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	@Autowired
	StringRedisTemplate redis;

	@BeforeEach
	void forgetEarlierCounts() {
		Set<String> keys = redis.keys("rl-itest:*");
		if (keys != null && !keys.isEmpty()) {
			redis.delete(keys);
		}
	}

	private void register(String name) {
		restTemplate.postForEntity("/api/auth/register", new RegisterRequest(name, name + "@example.com", "password123"), String.class);
	}

	private ResponseEntity<String> login(String name, String password) {
		return restTemplate.postForEntity("/api/auth/login", new LoginRequest(name + "@example.com", password), String.class);
	}

	@Test
	void anAccountIsLockedAfterTooManyFailedSignInsEvenForTheRightPassword() {
		register("rl_victim");
		// registrations count too: start the others from a clean count
		forgetEarlierCounts();

		for (int i = 0; i < 3; i++) {
			assertThat(login("rl_victim", "wrong-" + i).getStatusCode().value()).as("failure %d is just refused", i + 1).isEqualTo(401);
		}
		ResponseEntity<String> locked = login("rl_victim", "password123");

		assertThat(locked.getStatusCode().value()).as("the right password does not help while locked").isEqualTo(429);
		assertThat(locked.getHeaders().getFirst("Retry-After")).as("says when to come back").isNotNull();
		assertThat(Long.parseLong(locked.getHeaders().getFirst("Retry-After"))).isBetween(1L, 900L);
	}

	@Test
	void anotherAccountFromTheSameAddressIsNotAffected() {
		register("rl_victim2");
		register("rl_bystander");
		forgetEarlierCounts();
		for (int i = 0; i < 3; i++) {
			login("rl_victim2", "wrong");
		}

		assertThat(login("rl_victim2", "password123").getStatusCode().value()).isEqualTo(429);
		assertThat(login("rl_bystander", "password123").getStatusCode().value()).as("a different email has its own count").isEqualTo(200);
	}

	@Test
	void aSuccessfulSignInWipesTheFailuresSoOnlyUnbrokenRunsCount() {
		register("rl_forgetful");
		forgetEarlierCounts();

		login("rl_forgetful", "wrong");
		login("rl_forgetful", "wrong");
		assertThat(login("rl_forgetful", "password123").getStatusCode().value()).isEqualTo(200);
		login("rl_forgetful", "wrong");
		login("rl_forgetful", "wrong");

		assertThat(login("rl_forgetful", "wrong").getStatusCode().value()).as("only the third failure of a new run").isEqualTo(401);
		assertThat(login("rl_forgetful", "wrong").getStatusCode().value()).as("and now it is locked").isEqualTo(429);
	}

	@Test
	void registrationsFromOneAddressAreLimited() {
		for (int i = 0; i < 3; i++) {
			assertThat(restTemplate.postForEntity("/api/auth/register",
					new RegisterRequest("rl_new" + i, "rl_new" + i + "@example.com", "password123"), String.class).getStatusCode().value())
					.as("registration %d", i + 1).isEqualTo(201);
		}

		ResponseEntity<String> refused = restTemplate.postForEntity("/api/auth/register",
				new RegisterRequest("rl_new3", "rl_new3@example.com", "password123"), String.class);

		assertThat(refused.getStatusCode().value()).isEqualTo(429);
		assertThat(refused.getHeaders().getFirst("Retry-After")).isNotNull();
	}

	@Test
	void guessingAcrossManyAccountsFromOneAddressIsStoppedToo() {
		// one try per account never locks an account, so the address has its own count of failures
		for (int i = 0; i < 6; i++) {
			assertThat(login("rl_nobody" + i, "wrong").getStatusCode().value()).as("failure %d", i + 1).isEqualTo(401);
		}

		ResponseEntity<String> refused = login("rl_nobody_else", "wrong");

		assertThat(refused.getStatusCode().value()).as("an account never tried before is refused too").isEqualTo(429);
		assertThat(refused.getHeaders().getFirst("Retry-After")).isNotNull();
	}

	@Test
	void theSameEmailInAnotherCaseSharesTheCount() {
		register("rl_casey");
		forgetEarlierCounts();
		for (int i = 0; i < 3; i++) {
			login("rl_casey", "wrong");
		}

		ResponseEntity<String> variant = restTemplate.postForEntity("/api/auth/login",
				new LoginRequest("RL_CASEY@EXAMPLE.COM", "wrong"), String.class);

		assertThat(variant.getStatusCode().value()).as("a capital letter is not a fresh start").isEqualTo(429);
	}

	@Test
	void signingInToYourOwnAccountDoesNotClearTheAddressesFailures() {
		register("rl_attacker");
		forgetEarlierCounts();
		for (int i = 0; i < 5; i++) {
			login("rl_spray" + i, "wrong");
		}

		// a guesser with an account of their own signs in between guesses, hoping to start over
		assertThat(login("rl_attacker", "password123").getStatusCode().value()).isEqualTo(200);
		assertThat(login("rl_spray5", "wrong").getStatusCode().value()).as("the sixth failure from this address").isEqualTo(401);

		assertThat(login("rl_spray6", "wrong").getStatusCode().value()).as("still counted, so now refused").isEqualTo(429);
	}

}
