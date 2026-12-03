package com.instaklon.identity.importer;

import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * {@code GET /actuator/identityimport} on the management port: the last runs of the copy from the monolith, newest first, with
 * their state (RUNNING, DONE, REFUSED, MISMATCH) and the sent and found counts.
 */
@Component
@Endpoint(id = "identityimport")
public class IdentityImportEndpoint {

	private final IdentityImporter importer;

	public IdentityImportEndpoint(IdentityImporter importer) {
		this.importer = importer;
	}

	@ReadOperation
	public Map<String, Object> runs() {
		List<Map<String, Object>> runs = importer.recentRuns(10);
		return Map.of("runs", runs);
	}

}
