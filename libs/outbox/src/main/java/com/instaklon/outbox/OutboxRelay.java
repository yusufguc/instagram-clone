package com.instaklon.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.instaklon.events.EventTypes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Sends what is waiting in the outbox to Kafka. At least once: a row is stamped sent only after Kafka has
 * acknowledged it, so a crash in between sends it again, and consumers must cope with seeing an event twice.
 * A batch stops at the first failure, so a Kafka outage costs one timeout per round, not one per event,
 * and everything stays queued in order for the next round.
 *
 * It runs on its own daemon thread and is started and stopped with the application. Stopping gives a round that is
 * under way a moment to finish and then lets go of it: a round stuck on a database or Kafka that has vanished (a
 * blocked socket read cannot be interrupted) must not hold up shutting the application down. The row it was
 * holding is simply picked up again later.
 */
public class OutboxRelay implements SmartLifecycle {

	private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
	private static final ObjectMapper JSON = new ObjectMapper();

	private final OutboxRepository outboxRepository;
	private final KafkaTemplate<String, Object> kafkaTemplate;
	private final TransactionTemplate transaction;
	private final int batchSize;
	private final Duration sendTimeout;
	private final Duration keepSent;
	private final long pollIntervalMs;
	private final Duration cleanupInterval;
	private final Duration stopWait;
	private final OutboxTracing tracing;
	private ScheduledExecutorService executor;
	private volatile boolean stopping;

	public OutboxRelay(OutboxRepository outboxRepository, KafkaTemplate<String, Object> kafkaTemplate,
			PlatformTransactionManager transactionManager,
			int batchSize,
			Duration sendTimeout,
			Duration keepSent,
			long pollIntervalMs,
			Duration cleanupInterval,
			Duration stopWait) {
		this(outboxRepository, kafkaTemplate, transactionManager, batchSize, sendTimeout, keepSent, pollIntervalMs,
				cleanupInterval, stopWait, OutboxTracing.NONE);
	}

	public OutboxRelay(OutboxRepository outboxRepository, KafkaTemplate<String, Object> kafkaTemplate,
			PlatformTransactionManager transactionManager,
			int batchSize,
			Duration sendTimeout,
			Duration keepSent,
			long pollIntervalMs,
			Duration cleanupInterval,
			Duration stopWait,
			OutboxTracing tracing) {
		this.tracing = tracing;
		this.outboxRepository = outboxRepository;
		this.kafkaTemplate = kafkaTemplate;
		this.transaction = new TransactionTemplate(transactionManager);
		this.batchSize = batchSize;
		this.sendTimeout = sendTimeout;
		this.keepSent = keepSent;
		this.pollIntervalMs = pollIntervalMs;
		this.cleanupInterval = cleanupInterval;
		this.stopWait = stopWait;
	}

	@Override
	public synchronized void start() {
		if (executor != null) {
			return;
		}
		stopping = false;
		executor = Executors.newSingleThreadScheduledExecutor(task -> {
			Thread thread = new Thread(task, "outbox-relay");
			thread.setDaemon(true);
			return thread;
		});
		executor.scheduleWithFixedDelay(this::run, 0, pollIntervalMs, TimeUnit.MILLISECONDS);
		executor.scheduleWithFixedDelay(this::deleteOldSent, cleanupInterval.toMillis(), cleanupInterval.toMillis(), TimeUnit.MILLISECONDS);
	}

	@Override
	public void stop() {
		ScheduledExecutorService stopped;
		synchronized (this) {
			stopped = executor;
			executor = null;
			stopping = true;
		}
		if (stopped == null) {
			return;
		}
		stopped.shutdownNow();
		try {
			stopped.awaitTermination(stopWait.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	@Override
	public synchronized boolean isRunning() {
		return executor != null;
	}

	void run() {
		try {
			// A full batch means more is waiting: carry on at once instead of sleeping a poll interval, which would
			// cap the rate at one batch per interval however fast Kafka is.
			int sent;
			do {
				sent = deliverBatch();
			}
			while (sent >= batchSize && !stopping && !Thread.currentThread().isInterrupted());
		}
		catch (RuntimeException e) {
			if (!stopping) {
				log.warn("outbox delivery round failed, will retry: {}", e.toString());
			}
		}
	}

	/** Sends one batch; returns how many events went out. Public so tests can run relays side by side. */
	public int deliverBatch() {
		Integer sent = transaction.execute(status -> {
			List<OutboxEvent> batch = outboxRepository.lockUnsent(batchSize);
			List<InFlight> inFlight = new ArrayList<>(batch.size());
			int delivered = 0;
			for (OutboxEvent event : batch) {
				Object payload;
				try {
					payload = rebuild(event);
				}
				catch (Exception e) {
					// The event itself is bad and always will be: set it aside so it cannot block the ones behind it.
					event.setFailedAt(Instant.now());
					event.setFailure(abbreviate(e.toString()));
					log.error("outbox event {} for {} can never be sent and was set aside: {}", event.getId(), event.getTopic(), e.toString());
					continue;
				}
				// Rows without a stored context (older rows, the sweeper's) simply start a new trace.
				try (OutboxTracing.Scope ignored = tracing.restore(event.getTraceParent())) {
					CompletableFuture<SendResult<String, Object>> sending = kafkaTemplate.send(event.getTopic(), event.getEventKey(), payload);
					inFlight.add(new InFlight(event, sending));
					if (sending.isCompletedExceptionally()) {
						break; // it failed at once (Kafka unreachable): queueing more behind it would only repeat the wait
					}
				}
				catch (Exception e) {
					log.warn("could not send outbox event {} to {}: {}", event.getId(), event.getTopic(), e.toString());
					break;
				}
			}
			// The whole batch is in flight; now collect the acknowledgements in order. Only what Kafka confirmed is
			// stamped sent, and the first failure ends the round: that event and everything after it are tried again,
			// in order, next round (an event behind it that did get through is then simply sent a second time, which
			// consumers already have to cope with).
			for (InFlight flight : inFlight) {
				try {
					flight.sending().get(sendTimeout.toMillis(), TimeUnit.MILLISECONDS);
					flight.event().setSentAt(Instant.now());
					delivered++;
				}
				catch (Exception e) {
					if (e instanceof InterruptedException) {
						Thread.currentThread().interrupt();
					}
					log.warn("could not send outbox event {} to {}: {}", flight.event().getId(), flight.event().getTopic(), e.toString());
					break;
				}
			}
			return delivered;
		});
		return sent == null ? 0 : sent;
	}

	private record InFlight(OutboxEvent event, CompletableFuture<SendResult<String, Object>> sending) {
	}

	/** Removes events delivered long ago; public so tests can run it. */
	public void deleteOldSent() {
		Integer deleted = transaction.execute(status -> outboxRepository.deleteSentBefore(Instant.now().minus(keepSent)));
		if (deleted != null && deleted > 0) {
			log.info("removed {} delivered outbox events", deleted);
		}
	}

	private static String abbreviate(String text) {
		return text.length() <= 500 ? text : text.substring(0, 500);
	}

	// Only registered event types are rebuilt from the table; the registry also understands the class names that rows
	// written by an older version (or by an instance still running during a rolling deploy) carry.
	private Object rebuild(OutboxEvent event) throws Exception {
		Class<?> type;
		try {
			type = EventTypes.resolve(event.getPayloadType());
		}
		catch (IllegalArgumentException e) {
			throw new IllegalStateException("refusing to rebuild an event of type " + event.getPayloadType(), e);
		}
		return JSON.readValue(event.getPayload(), type);
	}

}
