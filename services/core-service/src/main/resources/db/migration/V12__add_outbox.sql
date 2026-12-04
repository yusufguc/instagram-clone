-- Events waiting to be sent to Kafka. A row is written in the same transaction as the change that causes
-- the event, so the two stand or fall together; a relay delivers the rows afterwards and stamps sent_at.
CREATE TABLE outbox_events (
    id BIGSERIAL PRIMARY KEY,
    topic VARCHAR(100) NOT NULL,
    event_key VARCHAR(100) NOT NULL,
    payload_type VARCHAR(200) NOT NULL,
    payload TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    sent_at TIMESTAMPTZ,
    -- set when the event itself can never be sent (unknown type, unreadable payload): it is set aside, not retried
    failed_at TIMESTAMPTZ,
    failure VARCHAR(500)
);

-- The relay only ever reads what is still waiting, oldest first.
CREATE INDEX idx_outbox_unsent ON outbox_events (id) WHERE sent_at IS NULL AND failed_at IS NULL;
-- Cleaning up sent rows goes by age.
CREATE INDEX idx_outbox_sent_at ON outbox_events (sent_at) WHERE sent_at IS NOT NULL;
