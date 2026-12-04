-- media-service starts to record who owns each photo and which post uses it (ADR-0014, step 2). It learns about new
-- posts from the post-uploaded event (which now carries the thumbnail key), but not about the posts that already exist.
-- Export every post that has a photo, once, through the outbox: the service stores the row as it is, post id,
-- thumbnail key and created_at included. Same approach as V13, V20, V21 and V22. Key = the owner, so one user's photos
-- stay in order.
-- No derived eventId is needed here (unlike V22): media_key is a natural key, unique and never changed, so the service
-- upserts on it and a copy that runs twice, or arrives after the post-uploaded event of the same photo, is harmless.
INSERT INTO outbox_events (topic, event_key, payload_type, payload)
SELECT 'media-imports', p.user_id::text, 'media-imported',
       jsonb_build_object(
           'mediaKey', p.media_key,
           'thumbnailKey', p.thumbnail_key,
           'ownerUserId', p.user_id,
           'postId', p.id,
           'createdAtMillis', floor(extract(epoch from p.created_at) * 1000)::bigint)::text
FROM posts p
WHERE p.media_key IS NOT NULL
ORDER BY p.id;
