CREATE TABLE notifications (
    id BIGSERIAL PRIMARY KEY,
    recipient_user_id BIGINT NOT NULL REFERENCES users(id),
    type VARCHAR(20) NOT NULL CHECK (type IN ('FOLLOW', 'LIKE', 'COMMENT', 'POST_REJECTED')),
    actor_user_id BIGINT REFERENCES users(id),
    post_id BIGINT REFERENCES posts(id),
    read BOOLEAN NOT NULL DEFAULT false,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_notifications_recipient ON notifications (recipient_user_id, created_at DESC);
