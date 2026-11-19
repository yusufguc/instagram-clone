package com.instaklon.gateway;

import com.nimbusds.jose.jwk.RSAKey;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * An upstream that is up but does not behave. Not answering in time is the same "cannot answer right now" as a refused
 * connection (503). Answering with something that is not HTTP, or hanging up mid-answer, is a bad gateway (502): the
 * upstream is there and said something wrong. Both carry CORS headers and the 429's JSON shape.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
		"management.server.port=0",
		"management.tracing.export.otlp.enabled=false",
		"spring.cloud.gateway.server.webflux.httpclient.response-timeout=1s"
})
@AutoConfigureWebTestClient
class UpstreamMisbehavingTest {

	static final String FRONTEND_ORIGIN = "http://localhost:5173";

	static final RSAKey KEY = Tokens.newKey();
	static final JwksStub JWKS = new JwksStub(KEY);
	/** Accepts the connection and never says anything. */
	static final RawStub SILENT = new RawStub(false);
	/** Accepts, reads the request, writes something that is not HTTP and closes. */
	static final RawStub NOT_HTTP = new RawStub(true);

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add("GATEWAY_JWKS_URI", JWKS::uri);
		registry.add("GATEWAY_MONOLITH_URI", SILENT::uri);
		registry.add("GATEWAY_MODERATION_URI", NOT_HTTP::uri);
		registry.add("spring.data.redis.host", SharedRedis::host);
		registry.add("spring.data.redis.port", SharedRedis::port);
	}

	@Autowired
	WebTestClient client;

	private static final String AUTH = "Bearer " + Tokens.valid(KEY, "7");

	@AfterAll
	static void stop() {
		SILENT.stop();
		NOT_HTTP.stop();
	}

	@Test
	void anUpstreamThatDoesNotAnswerInTimeIs503() {
		client.mutate().responseTimeout(Duration.ofSeconds(10)).build()
				.get().uri("/api/feed").header(HttpHeaders.AUTHORIZATION, AUTH).header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN).exchange()
				.expectStatus().isEqualTo(503)
				.expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONTEND_ORIGIN)
				.expectBody().jsonPath("$.error").isEqualTo("service unavailable, try again later");
	}

	@Test
	void anUpstreamThatAnswersWithSomethingThatIsNotHttpIs502() {
		client.get().uri("/api/admin/moderation/flagged").header(HttpHeaders.AUTHORIZATION, AUTH).header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN).exchange()
				.expectStatus().isEqualTo(502)
				.expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONTEND_ORIGIN)
				.expectBody().jsonPath("$.error").isEqualTo("bad response from upstream service");
	}

	/** A server that misbehaves on purpose, which the JDK's HttpServer cannot. */
	static final class RawStub {

		private final ServerSocket server;
		private final List<Socket> open = new CopyOnWriteArrayList<>();

		RawStub(boolean answerWithGarbage) {
			try {
				server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
			}
			catch (IOException e) {
				throw new IllegalStateException(e);
			}
			Thread acceptor = new Thread(() -> {
				while (!server.isClosed()) {
					try {
						Socket socket = server.accept();
						open.add(socket);
						if (answerWithGarbage) {
							new Thread(() -> garbage(socket)).start();
						}
					}
					catch (IOException e) {
						return;
					}
				}
			}, "raw-stub");
			acceptor.setDaemon(true);
			acceptor.start();
		}

		private static void garbage(Socket socket) {
			try {
				socket.getInputStream().read(new byte[1024]);
				socket.getOutputStream().write("this is not http\r\n\r\n".getBytes());
				socket.getOutputStream().flush();
				socket.close();
			}
			catch (IOException ignored) {
				// the test only cares what the gateway makes of it
			}
		}

		String uri() {
			return "http://127.0.0.1:" + server.getLocalPort();
		}

		void stop() {
			try {
				server.close();
				for (Socket socket : open) {
					socket.close();
				}
			}
			catch (IOException ignored) {
				// shutting down
			}
		}

	}

}
