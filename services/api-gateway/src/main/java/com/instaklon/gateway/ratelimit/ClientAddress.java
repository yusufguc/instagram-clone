package com.instaklon.gateway.ratelimit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;

import java.net.InetSocketAddress;
import java.util.regex.Pattern;

/**
 * The address the limiter counts: the one the connection came from. Only when that is a trusted proxy (the gateway's
 * existing trusted-proxies setting, which trusts nobody by default) is X-Forwarded-For believed, and then only the
 * entries the proxies themselves appended: reading from the right, the first address that is not a trusted proxy.
 * Whatever a client wrote at the front of the header is never reached.
 */
@Component
public class ClientAddress {

	private final Pattern trustedProxies;

	public ClientAddress(@Value("${spring.cloud.gateway.server.webflux.trusted-proxies}") String trustedProxies) {
		this.trustedProxies = Pattern.compile(trustedProxies);
	}

	public String of(ServerHttpRequest request) {
		InetSocketAddress remote = request.getRemoteAddress();
		String connection = remote == null || remote.getAddress() == null ? "unknown" : remote.getAddress().getHostAddress();
		if (!trusted(connection)) {
			return connection;
		}
		String header = request.getHeaders().getFirst("X-Forwarded-For");
		if (header == null) {
			return connection;
		}
		String[] chain = header.split(",");
		for (int i = chain.length - 1; i >= 0; i--) {
			String hop = chain[i].trim();
			if (!hop.isEmpty() && !trusted(hop)) {
				return hop;
			}
		}
		return connection;
	}

	private boolean trusted(String address) {
		return trustedProxies.matcher(address).matches();
	}

}
