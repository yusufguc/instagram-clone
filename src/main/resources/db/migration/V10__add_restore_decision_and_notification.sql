ALTER TABLE moderation_decisions DROP CONSTRAINT moderation_decisions_decision_check;
ALTER TABLE moderation_decisions ADD CONSTRAINT moderation_decisions_decision_check
    CHECK (decision IN ('APPROVED', 'REJECTED', 'RESTORED'));

ALTER TABLE notifications DROP CONSTRAINT notifications_type_check;
ALTER TABLE notifications ADD CONSTRAINT notifications_type_check
    CHECK (type IN ('FOLLOW', 'FOLLOW_ACCEPTED', 'LIKE', 'COMMENT', 'POST_REJECTED', 'POST_RESTORED'));

-- The "rejected" list reads only the rejected posts, newest first.
CREATE INDEX idx_posts_rejected ON posts (id DESC) WHERE status = 'REJECTED';
