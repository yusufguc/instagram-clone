package com.instaklon.identitymove;

import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.annotation.WriteOperation;
import org.springframework.boot.actuate.endpoint.web.WebEndpointResponse;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Starts the copy of accounts and refresh tokens to identity-service, on the management port only:
 * {@code POST /actuator/identityexport} (409 unless the auth freeze is on, 200 with the run id and counts once Kafka has
 * everything); {@code GET} shows the last export of this process.
 */
@Component
@Endpoint(id = "identityexport")
public class IdentityExportEndpoint {

	private final IdentityExporter exporter;

	public IdentityExportEndpoint(IdentityExporter exporter) {
		this.exporter = exporter;
	}

	@ReadOperation
	public Map<String, Object> last() {
		IdentityExporter.Result last = exporter.last();
		return last == null ? Map.of() : describe(last);
	}

	@WriteOperation
	public WebEndpointResponse<Map<String, Object>> export() {
		try {
			return new WebEndpointResponse<>(describe(exporter.export()), 200);
		}
		catch (IdentityExporter.NotFrozenException | IdentityExporter.AlreadyRunningException e) {
			return new WebEndpointResponse<>(Map.of("error", e.getMessage()), 409);
		}
		catch (IdentityExporter.ExportFailedException e) {
			return new WebEndpointResponse<>(Map.of("error", e.getMessage()), 502);
		}
	}

	private static Map<String, Object> describe(IdentityExporter.Result result) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("runId", result.runId());
		body.put("topic", result.topic());
		body.put("users", result.users());
		body.put("refreshTokens", result.tokens());
		body.put("links", result.links());
		return body;
	}

}
