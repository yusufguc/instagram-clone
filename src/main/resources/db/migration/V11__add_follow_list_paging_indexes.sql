-- The follower/following lists page by follow id (newest follow first) within one (user, status):
-- the id in the index lets Postgres read a page straight off it instead of sorting every follow.
CREATE INDEX idx_follows_followee_status_id ON follows (followee_id, status, id DESC);
CREATE INDEX idx_follows_follower_status_id ON follows (follower_id, status, id DESC);

-- They are prefixes of the new ones.
DROP INDEX idx_follows_followee_status;
DROP INDEX idx_follows_follower_status;
