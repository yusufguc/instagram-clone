package com.instaklon.gateway;

import com.instaklon.gateway.ratelimit.ClientAddress;
import org.junit.jupiter.api.Test;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;

import java.net.InetSocketAddress;

import static org.assertj.core.api.Assertions.assertThat;

class ClientAddressTest {

	private static ServerHttpRequest from(String remote, String forwardedFor) {
		MockServerHttpRequest.BaseBuilder<?> builder = MockServerHttpRequest.get("/api/feed")
				.remoteAddress(new InetSocketAddress(remote, 4000));
		if (forwardedFor != null) {
			builder.header("X-Forwarded-For", forwardedFor);
		}
		return builder.build();
	}

	@Test
	void withNoTrustedProxyTheConnectionIsTheClientWhateverTheHeaderSays() {
		ClientAddress address = new ClientAddress("(?!)");

		assertThat(address.of(from("203.0.113.9", "6.6.6.6"))).isEqualTo("203.0.113.9");
	}

	@Test
	void aTrustedProxyIsSeenThroughToTheAddressItReports() {
		ClientAddress address = new ClientAddress("10\\..*");

		assertThat(address.of(from("10.0.0.5", "198.51.100.7"))).isEqualTo("198.51.100.7");
	}

	@Test
	void whatTheClientPutInFrontOfTheForwardedChainIsIgnored() {
		ClientAddress address = new ClientAddress("10\\..*");

		assertThat(address.of(from("10.0.0.5", "6.6.6.6, 198.51.100.7, 10.0.0.9"))).isEqualTo("198.51.100.7");
	}

	@Test
	void aProxyThatIsNotTrustedIsNotBelieved() {
		ClientAddress address = new ClientAddress("10\\..*");

		assertThat(address.of(from("192.0.2.1", "198.51.100.7"))).isEqualTo("192.0.2.1");
	}

	@Test
	void aTrustedProxyThatSaysNothingIsTheClientItself() {
		ClientAddress address = new ClientAddress("10\\..*");

		assertThat(address.of(from("10.0.0.5", null))).isEqualTo("10.0.0.5");
	}

}
