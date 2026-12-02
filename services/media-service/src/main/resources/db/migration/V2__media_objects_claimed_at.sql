-- When CheckOwner last confirmed that the caller owns this photo, that is, when the monolith was about to attach it to
-- a post (ADR-0014 step 6).
--
-- post_id arrives later, through the post-uploaded event, so for a short time a photo that was just posted still looks
-- unposted. The orphan cleanup treats a photo claimed within its grace period as in use, which closes that window: it
-- cannot delete a photo whose post is being created. null: nobody has claimed it.
ALTER TABLE media_objects ADD COLUMN claimed_at timestamptz;
