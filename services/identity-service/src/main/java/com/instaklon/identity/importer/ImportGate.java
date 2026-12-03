package com.instaklon.identity.importer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Whether the auth API may answer yet (ADR-0017 step 4b). With {@code app.import.required=true} (development compose) the service
 * stays closed until {@code identity_import_runs} has a DONE run: a gateway routed here before the monolith's accounts were copied
 * would answer every refresh with 401 (signing everybody out), and a registration would take id 1 and, through {@code user-events},
 * overwrite the username of the existing user 1 in core. Once open it stays open and the table is never read again; while closed
 * it is read at most every {@code app.import.recheck-interval}. With the setting false (the bench, which starts switched with
 * nothing to import) it is open from the start.
 */
@Component
public class ImportGate {

	private static final Logger log = LoggerFactory.getLogger(ImportGate.class);

	private final JdbcTemplate jdbc;
	private final long recheckNanos;
	private volatile boolean open;
	private volatile long lastCheck;
	private volatile boolean everChecked;

	public ImportGate(JdbcTemplate jdbc, @Value("${app.import.required:false}") boolean required,
			@Value("${app.import.recheck-interval:PT3S}") Duration recheckInterval) {
		this.jdbc = jdbc;
		this.recheckNanos = recheckInterval.toNanos();
		this.open = !required;
		if (required) {
			log.warn("The auth API is closed (503) until an import run is DONE (app.import.required=true); run scripts/switch-to-identity.sh");
		}
	}

	public boolean isOpen() {
		if (open) {
			return true;
		}
		long now = System.nanoTime();
		if (everChecked && now - lastCheck < recheckNanos) {
			return false;
		}
		synchronized (this) {
			if (open) {
				return true;
			}
			everChecked = true;
			lastCheck = System.nanoTime();
			try {
				Long done = jdbc.queryForObject("SELECT count(*) FROM identity_import_runs WHERE state = 'DONE'", Long.class);
				if (done != null && done > 0) {
					open = true;
					log.info("An import run is DONE: the auth API is open");
				}
			}
			catch (RuntimeException e) {
				log.warn("Could not read identity_import_runs, the auth API stays closed: {}", e.getMessage());
			}
			return open;
		}
	}

}
