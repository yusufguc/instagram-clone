package com.instaklon.moderationservice;

import com.nimbusds.jose.jwk.RSAKey;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Only an admin's valid access token opens the admin API; answers match core-service's (empty 401, 403). */
@AutoConfigureMockMvc
class AdminSecurityTest extends ServiceTestBase {

	@DynamicPropertySource
	static void keys(DynamicPropertyRegistry registry) {
		sharedJwks(registry);
	}

	@Autowired
	MockMvc mvc;

	private static String bearer(String token) {
		return "Bearer " + token;
	}

	@Test
	void noTokenIsAnEmptyUnauthorized() throws Exception {
		mvc.perform(get("/api/admin/moderation/flagged")).andExpect(status().isUnauthorized()).andExpect(content().string(""));
		mvc.perform(post("/api/admin/moderation/posts/1/approve")).andExpect(status().isUnauthorized());
	}

	@Test
	void aTamperedTokenIsUnauthorized() throws Exception {
		// A user token whose payload was rewritten to say ADMIN after signing.
		mvc.perform(get("/api/admin/moderation/flagged").header(HttpHeaders.AUTHORIZATION, bearer(Tokens.tampered(KEY, "5"))))
				.andExpect(status().isUnauthorized()).andExpect(content().string(""));
	}

	@Test
	void anExpiredWrongIssuerUnsignedOrHs256TokenIsUnauthorized() throws Exception {
		for (String token : new String[] { Tokens.expired(KEY, "1"), Tokens.wrongIssuer(KEY, "1"), Tokens.unsigned("1"),
				Tokens.hs256(KEY, "1"), Tokens.admin(Tokens.newKey(), "1") }) {
			mvc.perform(get("/api/admin/moderation/flagged").header(HttpHeaders.AUTHORIZATION, bearer(token)))
					.andExpect(status().isUnauthorized());
		}
	}

	@Test
	void anOrdinaryUserIsForbiddenOnEveryAdminEndpoint() throws Exception {
		String user = bearer(Tokens.valid(KEY, "5"));
		for (String path : new String[] { "/api/admin/moderation/flagged", "/api/admin/moderation/flagged/count",
				"/api/admin/moderation/rejected" }) {
			mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, user)).andExpect(status().isForbidden());
		}
		for (String action : new String[] { "approve", "reject", "restore" }) {
			mvc.perform(post("/api/admin/moderation/posts/1/" + action).header(HttpHeaders.AUTHORIZATION, user))
					.andExpect(status().isForbidden());
		}
	}

	@Test
	void anAdminIsLetIn() throws Exception {
		mvc.perform(get("/api/admin/moderation/flagged/count").header(HttpHeaders.AUTHORIZATION, bearer(Tokens.admin(KEY, "9"))))
				.andExpect(status().isOk());
	}

	@Test
	void actuatorIsNotServedOnThePublicPort() throws Exception {
		// MockMvc is the public port: the actuator's own matcher matches nothing there, so it needs a token like the rest.
		mvc.perform(get("/actuator/prometheus")).andExpect(status().isUnauthorized());
	}

}
