package com.instaklon.notificationservice;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** identity-service's /.well-known/jwks.json: a key set that a test can swap, like identity-service restarting with a new key. */
final class JwksStub {

	private final AtomicReference<String> body = new AtomicReference<>();
	private final java.util.concurrent.atomic.AtomicBoolean failing = new java.util.concurrent.atomic.AtomicBoolean();
	private final AtomicInteger fetches = new AtomicInteger();
	private final HttpServer server;

	JwksStub(RSAKey... keys) {
		publish(keys);
		try {
			server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			server.createContext("/.well-known/jwks.json", exchange -> {
				fetches.incrementAndGet();
				if (failing.get()) {
					exchange.sendResponseHeaders(500, -1);
					exchange.close();
					return;
				}
				byte[] bytes = body.get().getBytes(StandardCharsets.UTF_8);
				exchange.getResponseHeaders().add("Content-Type", "application/json");
				exchange.sendResponseHeaders(200, bytes.length);
				exchange.getResponseBody().write(bytes);
				exchange.close();
			});
			server.start();
		}
		catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	void publish(RSAKey... keys) {
		body.set(new JWKSet(java.util.Arrays.stream(keys).map(RSAKey::toPublicJWK).map(k -> (com.nimbusds.jose.jwk.JWK) k).toList()).toString());
	}

	void failing(boolean failing) {
		this.failing.set(failing);
	}

	int fetches() {
		return fetches.get();
	}

	String uri() {
		return "http://127.0.0.1:" + server.getAddress().getPort() + "/.well-known/jwks.json";
	}

	void stop() {
		server.stop(0);
	}

}
