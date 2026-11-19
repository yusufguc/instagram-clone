package com.instaklon.gateway;

import io.netty.channel.ConnectTimeoutException;
import io.netty.handler.codec.DecoderException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebExceptionHandler;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.PrematureCloseException;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;

/**
 * What the browser is told when the service behind a route cannot be used.
 *
 * <ul>
 * <li><b>503</b>: the upstream cannot answer right now. Connection refused, no route or unknown host, connect timeout,
 * and no answer within the response timeout (Spring Cloud Gateway's own 504 for that is turned into 503 as well, so
 * the frontend and monitoring see one status for "the service is down or too slow").</li>
 * <li><b>502</b>: the upstream is there but its answer is unusable: it hung up mid-answer or sent something that is not
 * HTTP.</li>
 * </ul>
 *
 * Without this the first is a bare 500, which looks like a bug in the gateway. The body has the shape of the limiter's
 * 429 ({@code {"error": ...}}). The handler writes into the response as it is, so the CORS headers the security filters
 * already set stay on it and the browser can read the status. It only handles failures of a routed request; anything
 * else keeps Spring's default handling.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class UpstreamFailureHandler implements WebExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(UpstreamFailureHandler.class);

	@Override
	public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
		if (exchange.getResponse().isCommitted() || exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR) == null) {
			return Mono.error(ex);
		}
		HttpStatus status = statusFor(ex);
		if (status == null) {
			return Mono.error(ex);
		}
		log.warn("{} {} -> {}: {}", exchange.getRequest().getMethod(), exchange.getRequest().getPath(), status.value(), rootMessage(ex));
		String message = status == HttpStatus.SERVICE_UNAVAILABLE ? "service unavailable, try again later" : "bad response from upstream service";
		var out = exchange.getResponse();
		out.setStatusCode(status);
		out.getHeaders().setContentType(MediaType.APPLICATION_JSON);
		DataBuffer body = out.bufferFactory().wrap(("{\"error\":\"" + message + "\"}").getBytes(StandardCharsets.UTF_8));
		return out.writeWith(Mono.just(body));
	}

	/** null when the failure is none of the upstream's doing (a bug here stays a 500). */
	static HttpStatus statusFor(Throwable ex) {
		if (ex instanceof ResponseStatusException rse) {
			HttpStatusCode code = rse.getStatusCode();
			// Gateway's mapping of a response timeout.
			return code.value() == HttpStatus.GATEWAY_TIMEOUT.value() ? HttpStatus.SERVICE_UNAVAILABLE : null;
		}
		for (Throwable t = ex; t != null; t = t.getCause() == t ? null : t.getCause()) {
			if (t instanceof ConnectException || t instanceof ConnectTimeoutException || t instanceof UnknownHostException
					|| t instanceof NoRouteToHostException) {
				return HttpStatus.SERVICE_UNAVAILABLE;
			}
			if (t instanceof PrematureCloseException || t instanceof DecoderException || failedInHttpDecoder(t)) {
				return HttpStatus.BAD_GATEWAY;
			}
		}
		return null;
	}

	/** Netty reports an answer that is not HTTP (for example a bad version in the status line) as a bare IllegalArgumentException from its decoder. */
	private static boolean failedInHttpDecoder(Throwable t) {
		StackTraceElement[] trace = t.getStackTrace();
		return t instanceof IllegalArgumentException && trace.length > 0 && trace[0].getClassName().startsWith("io.netty.handler.codec.http.");
	}

	private static String rootMessage(Throwable ex) {
		Throwable t = ex;
		while (t.getCause() != null && t.getCause() != t) {
			t = t.getCause();
		}
		return t.getClass().getSimpleName() + ": " + t.getMessage();
	}

}
