package com.instaklon.gateway;

import com.sun.net.httpserver.HttpServer;
import org.springframework.http.HttpHeaders;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Stands in for core-service and records what reached it, so a test can tell "rejected" from "forwarded". */
final class UpstreamStub {

	/** bodyBytes: how many bytes of request body arrived. */
	record Seen(String method, String uri, HttpHeaders headers, long bodyBytes) {
	}

	private final List<Seen> seen = new CopyOnWriteArrayList<>();
	private final HttpServer server;

	UpstreamStub() {
		this("upstream");
	}

	UpstreamStub(String name) {
		try {
			server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			server.createContext("/", exchange -> {
				HttpHeaders headers = new HttpHeaders();
				exchange.getRequestHeaders().forEach(headers::addAll);
				long bodyBytes = exchange.getRequestBody().transferTo(java.io.OutputStream.nullOutputStream());
				seen.add(new Seen(exchange.getRequestMethod(), exchange.getRequestURI().toString(), headers, bodyBytes));
				byte[] body = (name + ":" + exchange.getRequestURI()).getBytes(StandardCharsets.UTF_8);
				exchange.getResponseHeaders().add("Set-Cookie", "refresh_token=abc; Path=/api/auth; HttpOnly");
				exchange.sendResponseHeaders(200, body.length);
				exchange.getResponseBody().write(body);
				exchange.close();
			});
			server.start();
		}
		catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	String uri() {
		return "http://127.0.0.1:" + server.getAddress().getPort();
	}

	List<Seen> seen() {
		return seen;
	}

	void forget() {
		seen.clear();
	}

	void stop() {
		server.stop(0);
	}

}
