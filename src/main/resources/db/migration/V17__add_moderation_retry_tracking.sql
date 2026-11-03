-- A post waits PENDING while its "post uploaded" event is moderated. If that never completes (the model was down
-- and the consumer gave up on the message), nothing else would ever retry it, so a sweeper asks again for posts
-- that have waited too long. These record when moderation was last asked for and how often it was asked again.
ALTER TABLE posts ADD COLUMN moderation_requested_at TIMESTAMPTZ NOT NULL DEFAULT now();
ALTER TABLE posts ADD COLUMN moderation_attempts INT NOT NULL DEFAULT 0;
UPDATE posts SET moderation_requested_at = created_at;

-- The sweeper only ever looks at what is still waiting.
CREATE INDEX idx_posts_pending_moderation ON posts (moderation_requested_at) WHERE status = 'PENDING';
