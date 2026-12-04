package com.instaklon.common.security;

import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * ADR-0017 step 5: this application signs nothing and has no key set of its own, so without app.auth.jwks-uri it must not start
 * (it used to fall back to its own key set, which is gone). The failure says what to set.
 */
class AccessTokenVerifierConfigurationTest {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withInitializer(context -> context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance()))
			.withUserConfiguration(AccessTokenVerifierConfiguration.class)
			.withPropertyValues("app.auth.jwks-min-refetch-interval=PT5S", "app.auth.jwks-cache-ttl=PT5M");

	@Test
	void aBlankJwksUriFailsStartupWithAMessageThatSaysWhatToSet() {
		runner.withPropertyValues("app.auth.jwks-uri=").run(context -> {
			assertThat(context).hasFailed();
			assertThat(context.getStartupFailure()).rootCause().isInstanceOf(IllegalStateException.class)
					.hasMessageContaining("app.auth.jwks-uri").hasMessageContaining("INSTAKLON_JWKS_URI")
					.hasMessageContaining("identity-service");
		});
	}

	@Test
	void anUnsetJwksUriFailsStartupToo() {
		runner.run(context -> assertThat(context).hasFailed());
	}

	@Test
	void aWhitespaceOnlyJwksUriFailsStartupToo() {
		assertThatThrownBy(() -> AccessTokenVerifierConfiguration.requireJwksUri("   ")).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void aConfiguredJwksUriStartsWithoutFetchingAnything() {
		// The key set is fetched on the first token, so identity-service need not be up when this application starts.
		runner.withPropertyValues("app.auth.jwks-uri=http://127.0.0.1:1/.well-known/jwks.json")
				.run(context -> assertThat(context).hasNotFailed().hasSingleBean(AccessTokenVerifier.class));
	}

}
