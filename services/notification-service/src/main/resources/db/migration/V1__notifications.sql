-- Same columns and meaning as the monolith's notifications table after its V6, V8, V10 and V16 (ADR-0013), so a later
-- step can copy rows one to one. No foreign keys: users and posts live in other databases.
CREATE TABLE notifications (
    id BIGSERIAL PRIMARY KEY,
    recipient_user_id BIGINT NOT NULL,
    type VARCHAR(20) NOT NULL CHECK (type IN ('FOLLOW', 'FOLLOW_ACCEPTED', 'LIKE', 'COMMENT', 'POST_REJECTED', 'POST_RESTORED')),
    actor_user_id BIGINT,
    post_id BIGINT,
    read BOOLEAN NOT NULL DEFAULT false,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    event_id UUID
);

CREATE INDEX idx_notifications_recipient ON notifications (recipient_user_id, created_at DESC);
-- The same event twice is one row; events from before event ids existed have none and are not constrained.
CREATE UNIQUE INDEX uq_notifications_event_id ON notifications (event_id) WHERE event_id IS NOT NULL;
-- Serves the consumer's "already told about this like" lookup. Not unique, as in the monolith: rows from before the rule may repeat.
CREATE INDEX idx_notifications_like_lookup ON notifications (recipient_user_id, actor_user_id, post_id) WHERE type = 'LIKE';
