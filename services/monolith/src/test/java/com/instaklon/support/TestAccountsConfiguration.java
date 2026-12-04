package com.instaklon.support;

import com.instaklon.user.UserEventConsumer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

/** Import this on a test class to get a {@link TestAccounts} bean. */
@TestConfiguration(proxyBeanMethods = false)
public class TestAccountsConfiguration {

	@Bean
	TestAccounts testAccounts(UserEventConsumer consumer, JdbcTemplate jdbc) {
		return new TestAccounts(consumer, jdbc);
	}

}
