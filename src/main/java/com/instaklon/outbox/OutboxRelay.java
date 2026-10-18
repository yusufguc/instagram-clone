package com.instaklon.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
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
@Component
public class OutboxRelay implements SmartLifecycle {

	private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
	private static final ObjectMapper JSON = new ObjectMapper();
	// Only our own event types are rebuilt from the table.
	private static final String ALLOWED_TYPES = "com.instaklon.";

	private final OutboxRepository outboxRepository;
	private final KafkaTemplate<String, Object> kafkaTemplate;
	private final TransactionTemplate transaction;
	private final int batchSize;
	private final Duration sendTimeout;
	private final Duration keepSent;
	private final long pollIntervalMs;
	private final Duration cleanupInterval;
	private final Duration stopWait;
	private ScheduledExecutorService executor;
	private volatile boolean stopping;

	public OutboxRelay(OutboxRepository outboxRepository, KafkaTemplate<String, Object> kafkaTemplate,
			PlatformTransactionManager transactionManager,
			@Value("${app.outbox.batch-size:100}") int batchSize,
			@Value("${app.outbox.send-timeout:PT10S}") Duration sendTimeout,
			@Value("${app.outbox.keep-sent:P1D}") Duration keepSent,
			@Value("${app.outbox.poll-interval-ms:500}") long pollIntervalMs,
			@Value("${app.outbox.cleanup-interval:PT1H}") Duration cleanupInterval,
			@Value("${app.outbox.stop-wait:PT3S}") Duration stopWait) {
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
			deliverBatch();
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
				try {
					kafkaTemplate.send(event.getTopic(), event.getEventKey(), payload).get(sendTimeout.toMillis(), TimeUnit.MILLISECONDS);
					event.setSentAt(Instant.now());
					delivered++;
				}
				catch (Exception e) {
					// Kafka, not the event, is the problem: stop here and try again, in order, next round.
					if (e instanceof InterruptedException) {
						Thread.currentThread().interrupt();
					}
					log.warn("could not send outbox event {} to {}: {}", event.getId(), event.getTopic(), e.toString());
					break;
				}
			}
			return delivered;
		});
		return sent == null ? 0 : sent;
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

	private Object rebuild(OutboxEvent event) throws Exception {
		if (!event.getPayloadType().startsWith(ALLOWED_TYPES)) {
			throw new IllegalStateException("refusing to rebuild an event of type " + event.getPayloadType());
		}
		return JSON.readValue(event.getPayload(), Class.forName(event.getPayloadType()));
	}

}
