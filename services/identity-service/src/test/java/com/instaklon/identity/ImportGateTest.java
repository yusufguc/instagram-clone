package com.instaklon.identity;

import com.instaklon.identity.importer.ImportGate;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The gate's own rules: open from the start when not required, re-read while closed, never read again once open. */
class ImportGateTest {

	@Test
	void notRequiredMeansOpenFromTheStartWithoutReadingTheTable() {
		JdbcTemplate jdbc = mock(JdbcTemplate.class);
		ImportGate gate = new ImportGate(jdbc, false, Duration.ofSeconds(3));

		assertThat(gate.isOpen()).isTrue();
		verify(jdbc, never()).queryForObject(anyString(), eq(Long.class));
	}

	@Test
	void requiredStaysClosedUntilADoneRunExistsAndThenNeverReadsAgain() {
		JdbcTemplate jdbc = mock(JdbcTemplate.class);
		when(jdbc.queryForObject(anyString(), eq(Long.class))).thenReturn(0L, 0L, 1L);
		ImportGate gate = new ImportGate(jdbc, true, Duration.ZERO);

		assertThat(gate.isOpen()).isFalse();
		assertThat(gate.isOpen()).isFalse();
		assertThat(gate.isOpen()).isTrue();
		assertThat(gate.isOpen()).isTrue();
		assertThat(gate.isOpen()).isTrue();

		verify(jdbc, times(3)).queryForObject(anyString(), eq(Long.class));
	}

	@Test
	void whileClosedTheTableIsReadAtMostOncePerInterval() {
		JdbcTemplate jdbc = mock(JdbcTemplate.class);
		when(jdbc.queryForObject(anyString(), eq(Long.class))).thenReturn(0L);
		ImportGate gate = new ImportGate(jdbc, true, Duration.ofMinutes(10));

		for (int i = 0; i < 50; i++) {
			assertThat(gate.isOpen()).isFalse();
		}

		verify(jdbc, times(1)).queryForObject(anyString(), eq(Long.class));
	}

	@Test
	void aDatabaseErrorKeepsItClosed() {
		JdbcTemplate jdbc = mock(JdbcTemplate.class);
		when(jdbc.queryForObject(anyString(), eq(Long.class))).thenThrow(new IllegalStateException("db down"));

		assertThat(new ImportGate(jdbc, true, Duration.ZERO).isOpen()).isFalse();
	}

}
