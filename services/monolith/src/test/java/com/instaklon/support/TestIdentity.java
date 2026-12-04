package com.instaklon.support;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

/**
 * Plays identity-service for the application under test: one test-only signing key per JVM, and a small HTTP server that
 * publishes its key set at {@code /.well-known/jwks.json}. The tests point {@code app.auth.jwks-uri} at {@link #jwksUri()}.
 * Test code only; src/main has neither a key nor a key set.
 */
public final class TestIdentity {

	public static final TestSigningKey KEY = TestSigningKey.generate(null);

	private static final HttpServer SERVER = publish(KEY);

	private TestIdentity() {
	}

	public static String jwksUri() {
		return "http://127.0.0.1:" + SERVER.getAddress().getPort() + "/.well-known/jwks.json";
	}

	/** Publishes the key set of the given key on a random local port; the server is a daemon and ends with the JVM. */
	public static HttpServer publish(TestSigningKey key) {
		try {
			HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			byte[] body = key.publicKeySetJson().getBytes(StandardCharsets.UTF_8);
			server.createContext("/.well-known/jwks.json", exchange -> {
				exchange.getResponseHeaders().add("Content-Type", "application/json");
				exchange.sendResponseHeaders(200, body.length);
				exchange.getResponseBody().write(body);
				exchange.close();
			});
			server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool(runnable -> {
				Thread thread = new Thread(runnable, "test-identity-jwks");
				thread.setDaemon(true);
				return thread;
			}));
			server.start();
			return server;
		}
		catch (IOException e) {
			throw new IllegalStateException("could not start the test key set server", e);
		}
	}

	public static String jwksUri(HttpServer server) {
		return "http://127.0.0.1:" + server.getAddress().getPort() + "/.well-known/jwks.json";
	}

}
