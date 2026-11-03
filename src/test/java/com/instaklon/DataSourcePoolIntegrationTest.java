package com.instaklon;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Under ten times the target load, a pool of ten connections kept requests queueing for one while the processor was
 * at 30%, and the response time swung between 28 and 344 ms from one run to the next; with thirty it stayed
 * between 12 and 19 ms. The size is a setting, and what is shipped must be the measured one.
 */
class DataSourcePoolIntegrationTest extends IntegrationTestBase {

	@Autowired
	DataSource dataSource;

	@Test
	void theDefaultPoolIsTheSizeTheLoadTestSupports() throws Exception {
		HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);

		assertThat(pool.getMaximumPoolSize()).isEqualTo(30);
		assertThat(pool.getMinimumIdle()).as("idle connections are given back when the load goes away").isLessThan(30);
	}

}
