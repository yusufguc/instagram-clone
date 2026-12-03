package com.instaklon.common.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;

/** A verifier over the key set of a JwtKeys, without HTTP: what a service reading the published JWKS would hold. */
final class TestVerifiers {

	private TestVerifiers() {
	}

	static AccessTokenVerifier over(JwtKeys keys) {
		try {
			return new AccessTokenVerifier(new ImmutableJWKSet<>(JWKSet.parse(new ObjectMapper().writeValueAsString(keys.jwks()))));
		}
		catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

}
