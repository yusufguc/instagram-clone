package com.instaklon.media;

import com.instaklon.contracts.media.CheckOwnerReply;
import com.instaklon.contracts.media.CheckOwnerRequest;
import com.instaklon.contracts.media.MediaGrpc;
import com.instaklon.contracts.media.SignedUrlsRequest;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.StatusRuntimeException;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.grpc.ObservationGrpcClientInterceptor;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * core-service's one connection to media-service (ADR-0014): one channel, two calls with their own deadline and circuit
 * breaker each. Called {@code GrpcMediaUrls} until step 5 added the second call.
 *
 * <b>{@link #signedUrls}</b> asks for the browser's addresses of a page's images: one {@code GetSignedUrls} call per page of
 * posts, however many posts it has. The feed must not depend on media-service being up, so this call never throws: when it
 * fails, is too slow or the circuit is open, it logs one warning, counts
 * {@code instaklon.posts.images_skipped{reason=media_unavailable}} and returns an empty map. The caller then builds the
 * cards without {@code imageUrl} and {@code thumbnailUrl}, which the frontend already shows as a missing image.
 *
 * <b>{@link #checkOwner}</b> asks, before a post is created from a media key (step 5), whether this user uploaded that
 * photo. Here a failure cannot be hidden: nobody may post a photo whose owner is unknown, so the call throws
 * {@link MediaUnavailableException} (the API answers 503) after logging and counting
 * {@code instaklon.posts.create_unavailable{reason=media_unavailable}}. Deadline 1 s, no retry, a circuit breaker of its
 * own with the same settings as the other one (so an outage of the feed's call does not open this one, and the other way
 * round); an open circuit makes no call. "Not owned" and "no such key" are answers, not failures: they are
 * {@code Optional.empty()}, and they do not count against the breaker.
 *
 * Everything below describes the signed-URLs call and the channel they share:
 *
 * <ul>
 * <li>Deadline 300 ms and no retry: a page that waits for a second try is a page that is slow for everybody.</li>
 * <li>One circuit breaker with the settings of moderation-service's (the last 20 calls, 50% failures once 10 calls were
 * seen, 10 s open, then 3 probe calls half open). Every gRPC failure counts, whatever its status; an open circuit makes no
 * call at all, so a media-service that is down costs the feed nothing after the first few requests.</li>
 * <li>The trace continues into media-service: the channel carries Micrometer's client interceptor, which sends the
 * {@code traceparent} header. The channel is built by hand, so Spring's interceptors do not apply to it.</li>
 * <li>The channel is asked to connect at startup, so the first feed request does not spend its 300 ms on opening the
 * connection. Startup does not wait for it and does not fail when media-service is not running: gRPC keeps trying in the
 * background.</li>
 * <li>An open connection was not enough: measured on the benchmark, the first {@code GetSignedUrls} after a start took
 * 278 ms (198 ms of it inside media-service), so it hit the deadline and the first page was answered without images; the
 * second call took 61 ms and the median settled at 1.3 ms. Once the application is ready, one warm-up call with a dummy
 * key and a generous deadline pays that price on a background thread. The call waits for the channel to be ready (up to 60 s by
 * default), because core-service is ready in about 7 s and media-service in about 13 s: without waiting, the call would
 * usually fail at once on a channel that is still reconnecting and warm nothing. It does not use the circuit breaker and is not
 * counted as a skipped image, and its failure is only logged: media-service may simply not be up yet.</li>
 * <li>Recovery after an outage was slow: with media-service down about 25 s and back, images returned 38 s after it
 * restarted (19 s after it was ready). The half-open probes still failed at once with UNAVAILABLE, because the channel
 * was in gRPC's reconnect backoff, where calls are rejected without a connection attempt. When the circuit half-opens
 * the channel's backoff is reset, so it reconnects immediately and the probes find a connecting channel; a probe also waits for
 * the channel to be ready (within its deadline) instead of being rejected in the instant before it leaves
 * TRANSIENT_FAILURE. The first call after the reconnect can still be slow, as
 * media-service's gRPC path is cold (one probe hit the 300 ms deadline); that is accepted.</li>
 * </ul>
 */
@Component
public class MediaServiceClient implements DisposableBean {

	private static final Logger log = LoggerFactory.getLogger(MediaServiceClient.class);

	/** Not a real object: media-service signs any key. */
	static final String WARMUP_KEY = "warmup";

	private final ManagedChannel channel;
	private final MediaGrpc.MediaBlockingStub stub;
	private final Duration timeout;
	private final Duration checkOwnerTimeout;
	private final CircuitBreaker breaker;
	private final CircuitBreaker ownerBreaker;
	private final MeterRegistry meters;
	private final Duration warmupTimeout;

	public MediaServiceClient(ObservationRegistry observationRegistry, MeterRegistry meters,
			@Value("${app.media.grpc-target}") String target,
			@Value("${app.media.signed-urls-timeout}") Duration timeout,
			@Value("${app.media.check-owner-timeout:PT1S}") Duration checkOwnerTimeout,
			@Value("${app.media.warmup-timeout:PT60S}") Duration warmupTimeout) {
		// Plain text: media-service is on the internal network and nothing authenticates gRPC there (ADR-0014).
		this.channel = ManagedChannelBuilder.forTarget(target).usePlaintext()
				.intercept(new ObservationGrpcClientInterceptor(observationRegistry)).build();
		this.stub = MediaGrpc.newBlockingStub(channel);
		this.timeout = timeout;
		this.checkOwnerTimeout = checkOwnerTimeout;
		this.meters = meters;
		this.warmupTimeout = warmupTimeout;
		this.breaker = newBreaker("media-signed-urls");
		this.ownerBreaker = newBreaker("media-check-owner");
		// A circuit that half-opens lets probes through: they must find a channel that is connecting, not one sleeping in backoff.
		for (CircuitBreaker each : List.of(breaker, ownerBreaker)) {
			each.getEventPublisher().onStateTransition(event -> {
				if (event.getStateTransition().getToState() == CircuitBreaker.State.HALF_OPEN) {
					channel.resetConnectBackoff();
				}
			});
		}
		channel.getState(true);
	}

	/**
	 * The address of each key, signed for the browser. A key that is missing from the map has no address (media-service
	 * did not answer): the caller leaves that image out. Empty input makes no call.
	 */
	public Map<String, String> signedUrls(Collection<String> keys) {
		if (keys.isEmpty()) {
			return Map.of();
		}
		List<String> distinct = keys.stream().distinct().toList();
		try {
			return CircuitBreaker.decorateSupplier(breaker, () -> call(distinct)).get();
		}
		catch (CallNotPermittedException e) {
			return skipped("circuit " + breaker.getName() + " is open, no call made");
		}
		catch (MediaUnavailableException e) {
			return skipped(e.getMessage());
		}
	}

	/**
	 * The thumbnail key of the photo (null when it has none) if {@code userId} uploaded {@code mediaKey}; empty when the key is
	 * unknown or belongs to someone else (media-service does not tell which, and neither does this).
	 *
	 * @throws MediaUnavailableException media-service is unreachable, too slow, failed, or the circuit is open
	 */
	public Optional<OwnedMedia> checkOwner(String mediaKey, long userId) {
		try {
			CheckOwnerReply reply = CircuitBreaker.decorateSupplier(ownerBreaker, () -> callCheckOwner(mediaKey, userId)).get();
			if (!reply.getOwned()) {
				return Optional.empty();
			}
			return Optional.of(new OwnedMedia(reply.getThumbnailKey().isEmpty() ? null : reply.getThumbnailKey()));
		}
		catch (CallNotPermittedException e) {
			throw unavailableForCreate("circuit " + ownerBreaker.getName() + " is open, no call made", e);
		}
		catch (MediaUnavailableException e) {
			throw unavailableForCreate(e.getMessage(), e);
		}
	}

	/** What media-service said about a key that the user owns. */
	public record OwnedMedia(String thumbnailKey) {
	}

	private CheckOwnerReply callCheckOwner(String mediaKey, long userId) {
		try {
			return waitingWhenProbing(ownerBreaker).withDeadlineAfter(checkOwnerTimeout.toMillis(), TimeUnit.MILLISECONDS)
					.checkOwner(CheckOwnerRequest.newBuilder().setMediaKey(mediaKey).setUserId(userId).build());
		}
		catch (StatusRuntimeException e) {
			throw new MediaUnavailableException("media-service " + e.getStatus().getCode() + " on CheckOwner", e);
		}
	}

	private MediaUnavailableException unavailableForCreate(String reason, Throwable cause) {
		log.warn("post not created, media-service cannot confirm the photo: {}", reason);
		meters.counter("instaklon.posts.create_unavailable", "reason", "media_unavailable").increment();
		return cause instanceof MediaUnavailableException unavailable ? unavailable : new MediaUnavailableException(reason, cause);
	}

	/** Starts the warm-up call on a daemon thread, so that startup does not wait for it. */
	@EventListener(ApplicationReadyEvent.class)
	void warmUpInBackground() {
		Thread.ofPlatform().daemon().name("media-warmup").start(this::warmUp);
	}

	/**
	 * One {@code GetSignedUrls} call for a dummy key (media-service signs keys without checking that they exist), with the
	 * generous warm-up deadline, waiting for the channel to be ready. Outside the circuit breaker and the skipped-images counter; never throws.
	 */
	public void warmUp() {
		long started = System.nanoTime();
		try {
			stub.withWaitForReady().withDeadlineAfter(warmupTimeout.toMillis(), TimeUnit.MILLISECONDS)
					.getSignedUrls(SignedUrlsRequest.newBuilder().addKeys(WARMUP_KEY).build());
			log.info("GetSignedUrls warm-up took {} ms", (System.nanoTime() - started) / 1_000_000);
		}
		catch (RuntimeException e) {
			log.info("GetSignedUrls warm-up skipped, media-service is not ready: {}", e.toString());
			return;
		}
		// The same for CheckOwner (its first call reaches the database): the first post created after a start must not
		// spend its one second on cold code. A key nobody owns, user 0: the answer is "not owned".
		started = System.nanoTime();
		try {
			stub.withWaitForReady().withDeadlineAfter(warmupTimeout.toMillis(), TimeUnit.MILLISECONDS)
					.checkOwner(CheckOwnerRequest.newBuilder().setMediaKey(WARMUP_KEY).setUserId(0).build());
			log.info("CheckOwner warm-up took {} ms", (System.nanoTime() - started) / 1_000_000);
		}
		catch (RuntimeException e) {
			log.info("CheckOwner warm-up skipped: {}", e.toString());
		}
	}

	/** The signed-URLs circuit breaker, for tests that need to start from a closed circuit or to look at its state. */
	public CircuitBreaker breaker() {
		return breaker;
	}

	/** The CheckOwner circuit breaker, for the same. */
	public CircuitBreaker ownerBreaker() {
		return ownerBreaker;
	}

	private Map<String, String> call(List<String> keys) {
		try {
			return waitingWhenProbing(breaker).withDeadlineAfter(timeout.toMillis(), TimeUnit.MILLISECONDS)
					.getSignedUrls(SignedUrlsRequest.newBuilder().addAllKeys(keys).build()).getUrlsMap();
		}
		catch (StatusRuntimeException e) {
			// Whatever went wrong, the feed is better served without images than not at all.
			throw new MediaUnavailableException("media-service " + e.getStatus().getCode() + " on GetSignedUrls", e);
		}
	}

	/**
	 * A probe waits for the reconnect (within its deadline) instead of being rejected by a channel that has not yet left
	 * TRANSIENT_FAILURE; other calls stay fail-fast so that a down media-service costs the caller nothing.
	 */
	private MediaGrpc.MediaBlockingStub waitingWhenProbing(CircuitBreaker circuit) {
		return circuit.getState() == CircuitBreaker.State.HALF_OPEN ? stub.withWaitForReady() : stub;
	}

	private Map<String, String> skipped(String reason) {
		log.warn("posts are answered without images: {}", reason);
		meters.counter("instaklon.posts.images_skipped", "reason", "media_unavailable").increment();
		return Map.of();
	}

	private static CircuitBreaker newBreaker(String name) {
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
