-- The admin review queue (ADR-0012). One row per post the model did not clear: FLAGGED (an admin must decide) or REJECTED
-- (an admin may restore it). SAFE posts never get a row. The display columns come with the question (post-uploaded) or
-- with the seed event, because this service cannot read the monolith's tables.
CREATE TABLE review_items (
    post_id BIGINT PRIMARY KEY,
    author_id BIGINT NOT NULL,
    author_username VARCHAR(50) NOT NULL,
    caption VARCHAR(2200) NOT NULL,
    media_key TEXT,
    post_created_at TIMESTAMPTZ NOT NULL,
    verdict VARCHAR(10) NOT NULL CHECK (verdict IN ('FLAGGED', 'REJECTED')),
    -- Null for items seeded from the monolith that this service never scored.
    score DOUBLE PRECISION,
    -- What the review thinks the post's status is. Moves only by a conditional UPDATE, which is what makes a decision
    -- final and two admins deciding at once safe. PUBLISHED = an admin let it out.
    status VARCHAR(10) NOT NULL CHECK (status IN ('FLAGGED', 'REJECTED', 'PUBLISHED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- The queue is worked oldest first and the rejected list reads newest first; both read only a small part of the table.
CREATE INDEX idx_review_items_flagged ON review_items (post_created_at, post_id) WHERE status = 'FLAGGED';
CREATE INDEX idx_review_items_rejected ON review_items (post_id DESC) WHERE status = 'REJECTED';

-- Who decided what, in order. A post has at most two rows (reject, then restore).
CREATE TABLE review_decisions (
    id BIGSERIAL PRIMARY KEY,
    post_id BIGINT NOT NULL REFERENCES review_items (post_id),
    admin_user_id BIGINT NOT NULL,
    decision VARCHAR(10) NOT NULL CHECK (decision IN ('APPROVED', 'REJECTED', 'RESTORED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_review_decisions_post ON review_decisions (post_id);
