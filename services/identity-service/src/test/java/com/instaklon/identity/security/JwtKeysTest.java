package com.instaklon.identity.security;

import org.junit.jupiter.api.Test;

import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtKeysTest {

	private static java.security.KeyPair rsa() throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(2048);
		return generator.generateKeyPair();
	}

	private static String pem(String label, byte[] der) {
		return "-----BEGIN " + label + "-----\n" + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(der)
				+ "\n-----END " + label + "-----\n";
	}

	@Test
	void aPkcs8PrivateKeyPemIsLoadedAndItsPublicHalfIsDerived() throws Exception {
		java.security.KeyPair pair = rsa();

		JwtKeys keys = JwtKeys.fromPem(pem("PRIVATE KEY", pair.getPrivate().getEncoded()), "k1", "");

		assertThat(keys.kid()).isEqualTo("k1");
		assertThat(keys.publicKey()).isEqualTo((RSAPublicKey) pair.getPublic());
		assertThat((RSAPrivateKey) keys.signingKey()).isEqualTo(pair.getPrivate());
	}

	@Test
	void aPemWithEscapedNewlinesFromAnEnvironmentVariableIsAccepted() throws Exception {
		String pem = pem("PRIVATE KEY", rsa().getPrivate().getEncoded()).replace("\n", "\\n");

		assertThat(JwtKeys.fromPem(pem, "k1", "").kid()).isEqualTo("k1");
	}

	@Test
	void withoutAnExplicitKidTheKidIsAThumbprintOfThePublicKey() throws Exception {
		String pem = pem("PRIVATE KEY", rsa().getPrivate().getEncoded());

		JwtKeys keys = JwtKeys.fromPem(pem, "", "");

		assertThat(keys.kid()).isEqualTo(JwtKeys.thumbprint(keys.publicKey())).hasSize(43);
	}

	@Test
	void previousPublicKeysAreParsedFromOneOrMorePemBlocks() throws Exception {
		JwtKeys current = JwtKeys.generate("cur");
		RSAPublicKey a = (RSAPublicKey) rsa().getPublic();
		RSAPublicKey b = (RSAPublicKey) rsa().getPublic();
		String both = pem("PUBLIC KEY", a.getEncoded()) + pem("PUBLIC KEY", b.getEncoded());

		JwtKeys keys = JwtKeys.fromPem(pem("PRIVATE KEY", ((RSAPrivateKey) current.signingKey()).getEncoded()), "cur", both);

		assertThat(keys.previousPublicKeys()).containsExactly(a, b);
	}

	@Test
	void anUnreadablePrivateKeyFailsWithAClearMessage() {
		assertThatThrownBy(() -> JwtKeys.fromPem("-----BEGIN PRIVATE KEY-----\nbm9wZQ==\n-----END PRIVATE KEY-----", "k", ""))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("private key");
	}

	@Test
	void theJwksHoldsOnlyPublicParametersForTheCurrentAndPreviousKeys() throws Exception {
		JwtKeys previous = JwtKeys.generate("old");
		JwtKeys keys = JwtKeys.generate("new", List.of(previous.publicKey()));

		@SuppressWarnings("unchecked")
		List<Map<String, Object>> jwks = (List<Map<String, Object>>) keys.jwks().get("keys");

		assertThat(jwks).hasSize(2);
		assertThat(jwks.get(0)).containsEntry("kid", "new").containsEntry("kty", "RSA").containsEntry("alg", "RS256")
				.containsEntry("use", "sig");
		assertThat(jwks.get(1)).containsEntry("kid", JwtKeys.thumbprint(previous.publicKey()));
		assertThat(jwks).allSatisfy(jwk -> assertThat(jwk.keySet()).containsExactlyInAnyOrder("kty", "use", "alg", "kid", "n", "e"));
	}

}
