package com.instaklon.moderationservice.storage;

import com.instaklon.contracts.media.DownloadRequest;
import com.instaklon.contracts.media.MediaGrpc;
import com.instaklon.contracts.media.SignedUrlsRequest;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.micrometer.core.instrument.binder.grpc.ObservationGrpcClientInterceptor;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.concurrent.TimeUnit;

/**
 * Gets photos from media-service over gRPC (ADR-0014): the photo for the model, and the browser's addresses for the review queue.
 *
 * Each call has a deadline and a circuit breaker of its own, so a slow queue page cannot open the circuit that the
 * consumer's downloads depend on. Resilience4j's core libraries are wired by hand, not through its Spring Boot starter:
 * the order of retry and breaker is explicit here, and no proxies or extra auto-configuration are added to a service
 * that has to fit in 400 MiB.
 *
 * <ul>
 * <li>Download: deadline 2 s, one retry. The retry is inside the breaker, so one failed message is one failure for it
 * however many attempts it took, and an open breaker is not retried at all.</li>
 * <li>GetSignedUrls: deadline 300 ms, no retry (the admin queue answers without images while media-service is down).</li>
 * <li>Both: the breaker looks at the last 20 calls, opens at 50% failures (once 10 calls were seen), stays open 10 s and
 * then lets 3 probe calls through (half open). On Download only UNAVAILABLE and DEADLINE_EXCEEDED count as failures:
 * NOT_FOUND is an answer, so it counts as a success and is not retried. On GetSignedUrls every failure counts.</li>
 * <li>The trace continues into media-service: the channel carries Micrometer's client interceptor, which sends the
 * {@code traceparent} header with each call.</li>
 * </ul>
 */
@Component
public class GrpcMediaStorage implements MediaStorage, DisposableBean {

	private static final Logger log = LoggerFactory.getLogger(GrpcMediaStorage.class);

	// A photo may be 10 MB (ADR-0014) and gRPC refuses more than 4 MB by default: this channel accepts up to 11 MB.
	static final int MAX_INBOUND_MESSAGE_BYTES = 11 * 1024 * 1024;

	private final ManagedChannel channel;
	private final MediaGrpc.MediaBlockingStub stub;
	private final Duration downloadTimeout;
	private final Duration signedUrlsTimeout;
	private final CircuitBreaker downloadBreaker;
	private final CircuitBreaker signedUrlsBreaker;
	private final Retry downloadRetry;

	public GrpcMediaStorage(ObservationRegistry observationRegistry,
			@Value("${moderation.media.grpc-target:localhost:9085}") String target,
			@Value("${moderation.media.download-timeout:PT2S}") Duration downloadTimeout,
			@Value("${moderation.media.signed-urls-timeout:PT0.3S}") Duration signedUrlsTimeout,
			@Value("${moderation.media.download-retry-wait:PT0.1S}") Duration downloadRetryWait) {
		// Plain text: media-service is on the internal network and nothing authenticates gRPC there (ADR-0014).
		// The channel is built by hand, so Spring's channel factory interceptors do not apply: without this one the trace
		// breaks at media-service and its span starts a new trace.
		this.channel = ManagedChannelBuilder.forTarget(target).usePlaintext().maxInboundMessageSize(MAX_INBOUND_MESSAGE_BYTES)
				.intercept(new ObservationGrpcClientInterceptor(observationRegistry)).build();
		this.stub = MediaGrpc.newBlockingStub(channel);
		this.downloadTimeout = downloadTimeout;
		this.signedUrlsTimeout = signedUrlsTimeout;
		this.downloadBreaker = breaker("media-download");
		this.signedUrlsBreaker = breaker("media-signed-urls");
		// Same as core-service's MediaServiceClient: a circuit that half-opens lets probes through, and they must find a channel
		// that is connecting, not one sleeping in its reconnect backoff (which keeps growing while the circuit is open).
		for (CircuitBreaker each : List.of(downloadBreaker, signedUrlsBreaker)) {
			each.getEventPublisher().onStateTransition(event -> {
				if (event.getStateTransition().getToState() == CircuitBreaker.State.HALF_OPEN) {
					channel.resetConnectBackoff();
				}
			});
		}
		this.downloadRetry = Retry.of("media-download", RetryConfig.custom().maxAttempts(2).waitDuration(downloadRetryWait)
				.retryOnException(e -> e instanceof MediaUnavailableException).build());
	}

	@Override
	public byte[] download(String key) {
		Supplier<byte[]> withRetry = Retry.decorateSupplier(downloadRetry, () -> callDownload(key));
		return guarded(downloadBreaker, withRetry);
	}

	@Override
	public Map<String, String> presignedUrls(Collection<String> keys) {
		if (keys.isEmpty()) {
			return Map.of();
		}
		List<String> distinct = keys.stream().distinct().toList();
		Supplier<Map<String, String>> call = () -> callSignedUrls(distinct);
		return guarded(signedUrlsBreaker, call);
	}

	public CircuitBreaker downloadBreaker() {
		return downloadBreaker;
	}

	public CircuitBreaker signedUrlsBreaker() {
		return signedUrlsBreaker;
	}

	private byte[] callDownload(String key) {
		try {
			return waitingWhenProbing(downloadBreaker).withDeadlineAfter(downloadTimeout.toMillis(), TimeUnit.MILLISECONDS)
					.download(DownloadRequest.newBuilder().setKey(key).build()).getContent().toByteArray();
		}
		catch (StatusRuntimeException e) {
			Status.Code code = e.getStatus().getCode();
			if (code == Status.Code.NOT_FOUND) {
				throw new MediaNotFoundException(key, e);
			}
			if (isUnreachable(code)) {
				throw new MediaUnavailableException("media-service " + code + " on download of " + key, e);
			}
			throw new IllegalStateException("media-service failed with " + code + " on download of " + key, e);
		}
	}

	private Map<String, String> callSignedUrls(List<String> keys) {
		try {
			return waitingWhenProbing(signedUrlsBreaker).withDeadlineAfter(signedUrlsTimeout.toMillis(), TimeUnit.MILLISECONDS)
					.getSignedUrls(SignedUrlsRequest.newBuilder().addAllKeys(keys).build()).getUrlsMap();
		}
		catch (StatusRuntimeException e) {
			// Whatever went wrong, the queue is better served without images than not at all.
			throw new MediaUnavailableException("media-service " + e.getStatus().getCode() + " on GetSignedUrls", e);
		}
	}

	/**
	 * A probe waits for the reconnect (within its deadline) instead of being rejected by a channel that has not yet left
	 * TRANSIENT_FAILURE, as in core-service's client; other calls stay fail-fast so that a down media-service costs nothing.
	 */
	private MediaGrpc.MediaBlockingStub waitingWhenProbing(CircuitBreaker circuit) {
		return circuit.getState() == CircuitBreaker.State.HALF_OPEN ? stub.withWaitForReady() : stub;
	}

	private static boolean isUnreachable(Status.Code code) {
		return code == Status.Code.UNAVAILABLE || code == Status.Code.DEADLINE_EXCEEDED;
	}

	private static <T> T guarded(CircuitBreaker breaker, Supplier<T> call) {
		try {
			return CircuitBreaker.decorateSupplier(breaker, call).get();
		}
		catch (CallNotPermittedException e) {
			throw new MediaUnavailableException("media-service circuit " + breaker.getName() + " is open, no call made", e);
		}
	}

	private static CircuitBreaker breaker(String name) {
		CircuitBreaker breaker = CircuitBreaker.of(name, CircuitBreakerConfig.custom()
				.slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED).slidingWindowSize(20)
				.minimumNumberOfCalls(10).failureRateThreshold(50)
				.waitDurationInOpenState(Duration.ofSeconds(10)).permittedNumberOfCallsInHalfOpenState(3)
				.recordExceptions(MediaUnavailableException.class).build());
		breaker.getEventPublisher().onStateTransition(
				event -> log.warn("circuit {} changed state: {}", event.getCircuitBreakerName(), event.getStateTransition()));
		return breaker;
	}

	@Override
	public void destroy() throws InterruptedException {
		if (!channel.shutdown().awaitTermination(2, TimeUnit.SECONDS)) {
			// Calls still in flight would otherwise keep the channel's threads alive past the application's end.
			channel.shutdownNow();
		}
	}

}
