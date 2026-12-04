package com.instaklon.gateway.auth;

import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jwt.SignedJWT;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * identity-service's public keys, cached. A token whose key id is not in the cache makes the gateway fetch the set again
 * (a development core-service gets a new key at every start; in production a new key arrives with a rotation), but never
 * more often than once per {@code minRefetchInterval}: without that, a stream of tokens with made-up key ids would turn
 * every request into a request to core-service (Spring's own decoder has no such limit). Concurrent requests that need a
 * fetch share one. The cache also expires after {@code ttl}, so a key core-service has dropped does not stay trusted for
 * as long as the gateway runs. When a fetch fails the last known set keeps serving; with none at all the token cannot
 * be checked, which is an error (503), not a verdict on the token.
 */
final class RefreshingJwkSource implements Function<SignedJWT, Flux<JWK>> {

	private static final Logger log = LoggerFactory.getLogger(RefreshingJwkSource.class);

	private record Snapshot(JWKSet keys, long fetchedAtNanos) {
	}

	private final WebClient webClient;
	private final String uri;
	private final Duration minRefetchInterval;
	private final Duration ttl;
	private final Duration timeout;
	private final LongSupplier nanoClock;

	private volatile Snapshot snapshot;
	private volatile boolean lastFetchFailed;
	private Long lastAttemptNanos; // guarded by this
	private Mono<JWKSet> inFlight; // guarded by this

	RefreshingJwkSource(WebClient webClient, String uri, Duration minRefetchInterval, Duration ttl, LongSupplier nanoClock) {
		this.webClient = webClient;
		this.uri = uri;
		this.minRefetchInterval = minRefetchInterval;
		this.ttl = ttl;
		this.timeout = Duration.ofSeconds(2);
		this.nanoClock = nanoClock;
	}

	@Override
	public Flux<JWK> apply(SignedJWT jwt) {
		String kid = jwt.getHeader().getKeyID();
		if (kid == null) {
			return Flux.empty();
		}
		Snapshot known = snapshot;
		if (known != null && !expired(known)) {
			List<JWK> hit = known.keys().getKeys().stream().filter(key -> kid.equals(key.getKeyID())).toList();
			if (!hit.isEmpty()) {
				return Flux.fromIterable(hit);
			}
		}
		Mono<JWKSet> fetch = fetchIfAllowed();
		if (fetch == null) {
			// Tried too recently. If that try worked, this key id is simply unknown; if it failed, nobody can tell.
			List<JWK> stale = known == null ? List.of() : matching(known.keys(), kid);
			return stale.isEmpty() && (known == null || lastFetchFailed)
					? Flux.error(new JwkSetUnavailableException("retried too recently", null))
					: Flux.fromIterable(stale);
		}
		return fetch.flatMapMany(set -> Flux.fromIterable(matching(set, kid)))
				.onErrorResume(e -> {
					log.warn("Fetching the JWK set from {} failed: {}", uri, e.toString());
					List<JWK> stale = known == null ? List.of() : matching(known.keys(), kid);
					return stale.isEmpty()
							? Flux.error(new JwkSetUnavailableException("fetching failed", e))
							: Flux.fromIterable(stale);
				});
	}

	private static List<JWK> matching(JWKSet set, String kid) {
		return set.getKeys().stream().filter(key -> kid.equals(key.getKeyID())).toList();
	}

	private boolean expired(Snapshot s) {
		return nanoClock.getAsLong() - s.fetchedAtNanos() >= ttl.toNanos();
	}

	/** The shared fetch if one is running or one is allowed now; null when the last attempt is too recent. */
	private synchronized Mono<JWKSet> fetchIfAllowed() {
		if (inFlight != null) {
			return inFlight;
		}
		long now = nanoClock.getAsLong();
		if (lastAttemptNanos != null && now - lastAttemptNanos < minRefetchInterval.toNanos()) {
			return null;
		}
		lastAttemptNanos = now;
		inFlight = webClient.get().uri(uri).retrieve().bodyToMono(String.class)
				.timeout(timeout)
				.map(body -> {
					try {
						return JWKSet.parse(body);
					}
					catch (java.text.ParseException e) {
						throw new IllegalStateException("not a JWK set", e);
					}
				})
				.doOnNext(set -> {
					snapshot = new Snapshot(set, nanoClock.getAsLong());
					lastFetchFailed = false;
				})
				.doOnError(e -> lastFetchFailed = true)
				.doFinally(signal -> {
					synchronized (this) {
						inFlight = null;
					}
				})
				.cache();
		return inFlight;
	}

}
