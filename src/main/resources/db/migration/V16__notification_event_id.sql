ALTER TABLE notifications ADD COLUMN event_id UUID;
CREATE UNIQUE INDEX uq_notifications_event_id ON notifications (event_id) WHERE event_id IS NOT NULL;
CREATE INDEX idx_notifications_like_lookup ON notifications (recipient_user_id, actor_user_id, post_id) WHERE type = 'LIKE';
