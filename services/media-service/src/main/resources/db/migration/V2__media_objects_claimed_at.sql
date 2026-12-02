-- When CheckOwner last confirmed that the caller owns this photo, that is, when the monolith was about to attach it to
-- a post (ADR-0014 step 6).
--
-- post_id arrives later, through the post-uploaded event, so for a short time a photo that was just posted still looks
-- unposted, and if the consumer of that event is down or lagging for longer than the cleanup's grace, a published post's row
-- keeps a null post_id. The orphan cleanup therefore treats a claimed photo as in use forever and only deletes rows that
-- were never claimed. Cost: a photo whose CheckOwner passed but whose post was never saved stays (rare; the frontend retries
-- with the same key). null: nobody has claimed it.
ALTER TABLE media_objects ADD COLUMN claimed_at timestamptz;
