package com.instaklon.user;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class RefreshTokenCodecTest {

	private final RefreshTokenCodec codec = new RefreshTokenCodec("a-test-secret-that-is-long-enough-0123456789");

	@Test
	void aTokenIsTheRowNumberAndAProofThatOnlyTheServerCanMake() {
		String nonce = codec.newNonce();

		String token = codec.issue(42L, nonce);

		assertThat(token).matches("42\\.[A-Za-z0-9_-]{43}");
		assertThat(token).as("the nonce in the database is not the token").doesNotContain(nonce);
		assertThat(codec.issue(42L, nonce)).as("the same row always gives the same token").isEqualTo(token);
	}

	@Test
	void theTokenDependsOnTheRowTheNonceAndTheServerSecret() {
		String nonce = codec.newNonce();
		String token = codec.issue(1L, nonce);

		assertThat(codec.issue(2L, nonce)).isNotEqualTo(token);
		assertThat(codec.issue(1L, codec.newNonce())).isNotEqualTo(token);
		RefreshTokenCodec elsewhere = new RefreshTokenCodec("another-secret-entirely-0123456789-abcdefghij");
		assertThat(elsewhere.issue(1L, nonce).substring(2)).as("another server's secret makes another proof")
				.isNotEqualTo(token.substring(2));
		assertThat(elsewhere.matches(token, 1L, nonce)).isFalse();
	}

	@Test
	void nonceAreLongAndDoNotRepeat() {
		Set<String> seen = new HashSet<>();
		for (int i = 0; i < 1000; i++) {
			String nonce = codec.newNonce();
			assertThat(nonce.length()).isGreaterThanOrEqualTo(43);
			seen.add(nonce);
		}
		assertThat(seen).hasSize(1000);
	}

	@Test
	void matchesOnlyTheExactTokenOfThatRow() {
		String nonce = codec.newNonce();
		String token = codec.issue(7L, nonce);

		assertThat(codec.matches(token, 7L, nonce)).isTrue();
		assertThat(codec.matches(token, 8L, nonce)).as("another row").isFalse();
		assertThat(codec.matches(token, 7L, codec.newNonce())).as("another nonce").isFalse();
		String flipped = token.substring(0, token.length() - 1) + (token.endsWith("A") ? "B" : "A");
		assertThat(codec.matches(flipped, 7L, nonce)).as("one character off").isFalse();
		assertThat(codec.matches(token + "x", 7L, nonce)).as("one character longer").isFalse();
		assertThat(codec.matches(token.substring(0, token.length() - 1), 7L, nonce)).as("one character shorter").isFalse();
		assertThat(codec.matches("", 7L, nonce)).isFalse();
	}

	@Test
	void theClaimedRowNumberIsReadOnlyFromATokenShapedLikeOne() {
		String valid = codec.issue(123L, codec.newNonce());
		assertThat(codec.claimedId(valid)).hasValue(123L);

		for (String junk : new String[] { null, "", ".", "x", "abc.def", "123", "123.", ".abc", "-1." + valid.substring(4),
				"0." + valid.substring(4), "12 3." + valid.substring(4), "123.short", "123." + "A".repeat(200),
				"99999999999999999999." + valid.substring(4), "1e3." + valid.substring(4),
				"550e8400-e29b-41d4-a716-446655440000" }) {
			assertThat(codec.claimedId(junk)).as("not a token: " + junk).isEmpty();
		}
	}

}
