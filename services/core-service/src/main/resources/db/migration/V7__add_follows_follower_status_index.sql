-- Mirrors idx_follows_followee_status on the other direction: getFollowing
-- and FeedService.getFeed both query by (follower_id, status), which
-- previously only had the unique (follower_id, followee_id) index to lean
-- on — usable for the follower_id filter, not for the status filter.
CREATE INDEX idx_follows_follower_status ON follows (follower_id, status);
