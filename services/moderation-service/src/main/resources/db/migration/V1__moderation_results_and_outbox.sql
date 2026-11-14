-- What moderation-service decided about each post. One row per post: the primary key is what makes a repeated
-- question (the sweeper asks again, a message is delivered twice) cost no second model call.
CREATE TABLE moderation_results (
    post_id BIGINT PRIMARY KEY,
    author_id BIGINT,
    media_key TEXT,
    score DOUBLE PRECISION NOT NULL,
    verdict VARCHAR(10) NOT NULL CHECK (verdict IN ('SAFE', 'FLAGGED', 'REJECTED')),
    decided_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- The transactional outbox (libs/outbox README): this service's own table, in its own database.
CREATE TABLE outbox_events (
    id BIGSERIAL PRIMARY KEY,
    topic VARCHAR(100) NOT NULL,
    event_key VARCHAR(100) NOT NULL,
    payload_type VARCHAR(200) NOT NULL,
    payload TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    sent_at TIMESTAMPTZ,
    failed_at TIMESTAMPTZ,
    failure VARCHAR(500)
);
CREATE INDEX idx_outbox_unsent ON outbox_events (id) WHERE sent_at IS NULL AND failed_at IS NULL;
CREATE INDEX idx_outbox_sent_at ON outbox_events (sent_at) WHERE sent_at IS NOT NULL;
