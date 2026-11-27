-- One row per stored photo: who uploaded it and which post it ended up on (ADR-0014).
--
-- No foreign keys: users and posts live in the monolith's database, not in this one, so the database cannot check
-- owner_user_id or post_id. media-service is told about them (a user id in a call, a post id in an event) and the
-- ownership copy is compared with the monolith's posts row by row (step 2). Same trade as moderation-service's
-- review_items.
CREATE TABLE media_objects (
    media_key      text        PRIMARY KEY,
    thumbnail_key  text,
    owner_user_id  bigint      NOT NULL,
    -- null: uploaded but not (yet) attached to a post
    post_id        bigint,
    created_at     timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_media_objects_post_id ON media_objects (post_id);
