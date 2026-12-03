package com.instaklon.identity.importer;

import com.instaklon.events.Topics;
import com.instaklon.events.identity.IdentityImportEnd;
import com.instaklon.events.identity.IdentityImportedLink;
import com.instaklon.events.identity.IdentityImportedToken;
import com.instaklon.events.identity.IdentityImportedUser;
import org.springframework.kafka.annotation.KafkaHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Reads the {@code identity-imports} topic (ADR-0017 step 4) in a consumer group of its own, from the earliest offset, so a run
 * sent before this service was up is read. Dormant until the monolith exports. Failures follow the shared policy of libs/outbox:
 * a failing message is retried with a back-off and then dead-lettered.
 */
@Component
@KafkaListener(topics = Topics.IDENTITY_IMPORTS, groupId = IdentityImportConsumer.GROUP_ID)
public class IdentityImportConsumer {

	static final String GROUP_ID = "identity-service-import";

	private final IdentityImporter importer;

	public IdentityImportConsumer(IdentityImporter importer) {
		this.importer = importer;
	}

	@KafkaHandler
	void onUser(IdentityImportedUser user) {
		importer.onUser(user);
	}

	@KafkaHandler
	void onToken(IdentityImportedToken token) {
		importer.onToken(token);
	}

	@KafkaHandler
	void onLink(IdentityImportedLink link) {
		importer.onLink(link);
	}

	@KafkaHandler
	void onEnd(IdentityImportEnd end) {
		importer.onEnd(end);
	}

}
