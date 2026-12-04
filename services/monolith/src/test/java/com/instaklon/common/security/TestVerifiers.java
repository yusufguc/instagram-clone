package com.instaklon.common.security;

import com.instaklon.support.TestSigningKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;

/** A verifier over a key set, without HTTP: what a service reading the published JWKS would hold. */
final class TestVerifiers {

	private TestVerifiers() {
	}

	static AccessTokenVerifier over(TestSigningKey... keys) {
		JWKSet merged = new JWKSet(java.util.Arrays.stream(keys).flatMap(key -> key.publicKeySet().getKeys().stream()).toList());
		return new AccessTokenVerifier(new ImmutableJWKSet<>(merged));
	}

}
