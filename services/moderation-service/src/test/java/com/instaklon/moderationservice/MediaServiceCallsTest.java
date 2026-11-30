package com.instaklon.moderationservice;

import com.instaklon.events.Topics;
import com.instaklon.events.post.PostUploadedEvent;
import com.instaklon.moderationservice.storage.MediaUnavailableException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.grpc.Status;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * moderation-service reads photos from media-service (ADR-0014): the real gRPC client against a fake server that counts the
 * requests reaching it. What matters here is what happens when media-service is not there: the message is skipped, not
 * dead-lettered, and the circuit breaker stops the calls; a photo that does not exist is still an error.
 */
class MediaServiceCallsTest extends ServiceTestBase {

	private static final AtomicLong IDS = new AtomicLong(300_000);
	@Autowired
	KafkaTemplate<String, Object> kafkaTemplate;

	@Autowired
	ModerationResultRepository results;

	@Autowired
	MeterRegistry metrics;

	@AfterEach
	void resetChecker() {
		TestBeans.CHECKER.reset();
	}

	private double skippedForMedia() {
		return metrics.counter("instaklon.moderation.skipped", "reason", "media_unavailable").count();
	}

	private PostUploadedEvent uploaded(int scorePercent) {
		long postId = IDS.incrementAndGet();
		String key = "posts/" + UUID.randomUUID() + ".png";
		TestBeans.STORAGE.put(key, scorePercent);
		return new PostUploadedEvent(postId, 7L, key, "ayse", "caption " + postId, 1_700_000_000_000L + postId, null);
	}

	private void send(PostUploadedEvent event) throws Exception {
		kafkaTemplate.send(Topics.POST_UPLOADED, String.valueOf(event.postId()), event).get();
	}

	/** Sends one more, healthy, message and waits for its result: on one partition, everything before it has been handled. */
	private void drainWithAHealthyMessage() throws Exception {
		TestBeans.STORAGE.failWith = null;
		TestBeans.STORAGE.delayMillis = 0;
		mediaClient.downloadBreaker().reset();
		PostUploadedEvent healthy = uploaded(10);
		send(healthy);
		await().atMost(Duration.ofSeconds(20)).until(() -> results.existsById(healthy.postId()));
	}

	private List<ConsumerRecord<String, String>> deadLettersFor(long postId) {
		Properties props = new Properties();
		props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
		props.put(ConsumerConfig.GROUP_ID_CONFIG, "check-" + System.nanoTime());
		props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
		props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		List<ConsumerRecord<String, String>> found = new ArrayList<>();
		try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
			consumer.subscribe(List.of(Topics.POST_UPLOADED + ".DLT"));
			long until = System.currentTimeMillis() + 3_000;
			while (System.currentTimeMillis() < until) {
				for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(300))) {
					if (String.valueOf(postId).equals(record.key())) {
						found.add(record);
					}
				}
			}
		}
		return found;
	}

	// ---- the photo comes from media-service ----

	@Test
	void aDownloadThatSucceedsIsScoredAndTheResultStored() throws Exception {
		PostUploadedEvent event = uploaded(55);

		send(event);

		await().atMost(Duration.ofSeconds(20)).until(() -> results.existsById(event.postId()));
		assertThat(results.findById(event.postId()).orElseThrow().getVerdict().name()).isEqualTo("FLAGGED");
		assertThat(TestBeans.CHECKER.calls.get()).isEqualTo(1);
		assertThat(TestBeans.STORAGE.downloadCalls.get()).isEqualTo(1);
	}

	@Test
	void theDownloadCarriesTheTraceContextToMediaService() throws Exception {
		PostUploadedEvent event = uploaded(10);

		send(event);

		await().atMost(Duration.ofSeconds(20)).until(() -> results.existsById(event.postId()));
		assertThat(TestBeans.STORAGE.downloadTraceparents).hasSize(1);
		// version-traceid-spanid-flags. The sampled bit is the lowest one: 01, or 03 when the tracer also sets the
		// random-trace-id bit (W3C level 2). Sampling probability is 1.0 here, so a 00 would mean the span did not exist.
		assertThat(TestBeans.STORAGE.downloadTraceparents.get(0)).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-0[13]");
	}

	@Test
	void whenMediaServiceIsUnavailableTheMessageIsSkippedNotDeadLettered() throws Exception {
		double before = skippedForMedia();
		TestBeans.STORAGE.failWith = Status.UNAVAILABLE;
		PostUploadedEvent event = uploaded(10);

		send(event);
		await().atMost(Duration.ofSeconds(20)).until(() -> skippedForMedia() > before);
		drainWithAHealthyMessage();

		assertThat(skippedForMedia() - before).isEqualTo(1);
		assertThat(results.existsById(event.postId())).isFalse();
		// Only the healthy message reached the model.
		assertThat(TestBeans.CHECKER.calls.get()).isEqualTo(1);
		assertThat(deadLettersFor(event.postId())).isEmpty();
	}

	@Test
	void aDeadlineThatPassesIsTreatedLikeUnavailable() throws Exception {
		double before = skippedForMedia();
		// The test deadline is 0.5 s.
		TestBeans.STORAGE.delayMillis = 1500;
		PostUploadedEvent event = uploaded(10);

		send(event);
		await().atMost(Duration.ofSeconds(20)).until(() -> skippedForMedia() > before);
		drainWithAHealthyMessage();

		assertThat(skippedForMedia() - before).isEqualTo(1);
		assertThat(results.existsById(event.postId())).isFalse();
		assertThat(TestBeans.CHECKER.calls.get()).isEqualTo(1);
		assertThat(deadLettersFor(event.postId())).isEmpty();
	}

	@Test
	void aPhotoMediaServiceHasNeverSeenGoesTheDeadLetterRoute() throws Exception {
		double before = skippedForMedia();
		PostUploadedEvent event = new PostUploadedEvent(IDS.incrementAndGet(), 7L, "posts/never-uploaded.png", "ayse", "never",
				1_700_000_000_000L, null);

		send(event);

		await().atMost(Duration.ofSeconds(30)).until(() -> !deadLettersFor(event.postId()).isEmpty());
		// NOT_FOUND is an answer, not an outage: not skipped, not retried by the client, and the error handler's attempts
		// (3 in the test configuration) are the only requests.
		assertThat(skippedForMedia()).isEqualTo(before);
		assertThat(TestBeans.STORAGE.downloadCalls.get()).isEqualTo(3);
		assertThat(TestBeans.CHECKER.calls.get()).isZero();
		assertThat(results.existsById(event.postId())).isFalse();
		// An answer of any kind keeps the circuit closed.
		assertThat(mediaClient.downloadBreaker().getState()).isEqualTo(CircuitBreaker.State.CLOSED);
	}

	// ---- retry and circuit ----

	@Test
	void aFailedDownloadIsRetriedExactlyOnce() {
		TestBeans.STORAGE.failWith = Status.UNAVAILABLE;

		assertThatThrownBy(() -> mediaClient.download("posts/any.png")).isInstanceOf(MediaUnavailableException.class);

		assertThat(TestBeans.STORAGE.downloadCalls.get()).isEqualTo(2);
	}

	@Test
	void anOpenCircuitSendsNoRequestsAndDoesNotRetry() throws Exception {
		TestBeans.STORAGE.failWith = Status.UNAVAILABLE;
		// 10 calls are enough for the breaker to judge (50% failures of the last 20, at least 10 seen); each made 2 requests.
		for (int i = 0; i < 10; i++) {
			assertThatThrownBy(() -> mediaClient.download("posts/any.png")).isInstanceOf(MediaUnavailableException.class);
		}
		assertThat(mediaClient.downloadBreaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);
		int requestsWhenItOpened = TestBeans.STORAGE.downloadCalls.get();
		assertThat(requestsWhenItOpened).isEqualTo(20);

		assertThatThrownBy(() -> mediaClient.download("posts/any.png")).isInstanceOf(MediaUnavailableException.class)
				.hasMessageContaining("is open");
		// A message that arrives while the circuit is open is skipped without a single request.
		double before = skippedForMedia();
		PostUploadedEvent event = uploaded(10);
		send(event);
		await().atMost(Duration.ofSeconds(20)).until(() -> skippedForMedia() > before);

		assertThat(TestBeans.STORAGE.downloadCalls.get()).isEqualTo(requestsWhenItOpened);
		assertThat(results.existsById(event.postId())).isFalse();
		assertThat(deadLettersFor(event.postId())).isEmpty();
		// The queue's circuit is another one: it is still closed.
		assertThat(mediaClient.signedUrlsBreaker().getState()).isEqualTo(CircuitBreaker.State.CLOSED);
	}

	@Test
	void theCircuitClosesAgainAfterTheProbeCallsSucceed() throws Exception {
		TestBeans.STORAGE.failWith = Status.UNAVAILABLE;
		for (int i = 0; i < 10; i++) {
			assertThatThrownBy(() -> mediaClient.download("posts/any.png")).isInstanceOf(MediaUnavailableException.class);
		}
		assertThat(mediaClient.downloadBreaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);
		TestBeans.STORAGE.failWith = null;
		PostUploadedEvent event = uploaded(10);

		// The 10 s wait is the production value; the half-open state is entered the way the timer would, not waited for.
		mediaClient.downloadBreaker().transitionToHalfOpenState();
		for (int i = 0; i < 3; i++) {
			assertThat(mediaClient.download(event.mediaKey())).hasSize(1);
		}

		assertThat(mediaClient.downloadBreaker().getState()).isEqualTo(CircuitBreaker.State.CLOSED);
	}

}
