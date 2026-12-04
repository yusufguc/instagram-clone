ALTER TABLE users ADD COLUMN role VARCHAR(10) NOT NULL DEFAULT 'USER' CHECK (role IN ('USER', 'ADMIN'));

-- Who decided what about a flagged post; the posts table only keeps the outcome.
CREATE TABLE moderation_decisions (
    id BIGSERIAL PRIMARY KEY,
    post_id BIGINT NOT NULL REFERENCES posts(id),
    admin_user_id BIGINT NOT NULL REFERENCES users(id),
    decision VARCHAR(10) NOT NULL CHECK (decision IN ('APPROVED', 'REJECTED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_moderation_decisions_post ON moderation_decisions (post_id);

-- The review queue reads only the (few) flagged posts, oldest first.
CREATE INDEX idx_posts_flagged_queue ON posts (created_at, id) WHERE status = 'FLAGGED';
