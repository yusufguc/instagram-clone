package com.instaklon.outbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "outbox_events")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OutboxEvent {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(nullable = false, length = 100)
	private String topic;

	@Column(name = "event_key", nullable = false, length = 100)
	private String eventKey;

	@Column(name = "payload_type", nullable = false, length = 200)
	private String payloadType;

	@Column(nullable = false)
	private String payload;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	// W3C traceparent of the trace that was active when the row was written; null when there was none.
	@Column(name = "trace_parent", length = 55)
	private String traceParent;

	@Column(name = "sent_at")
	private Instant sentAt;

	@Column(name = "failed_at")
	private Instant failedAt;

	@Column(length = 500)
	private String failure;

	@PrePersist
	void onCreate() {
		if (createdAt == null) {
			createdAt = Instant.now();
		}
	}

}
