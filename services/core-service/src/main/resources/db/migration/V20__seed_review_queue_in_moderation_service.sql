-- The admin review queue moved to moderation-service (ADR-0012), which only knows the posts it scored after it learned to
-- keep display data. Queue the FLAGGED and REJECTED posts that exist now, so the new queue starts with them; the
-- consumer ignores a post it already has a review item for. Same approach as V13.
-- moderation_decisions is no longer written (the service keeps the decisions now); the table stays as history.
INSERT INTO outbox_events (topic, event_key, payload_type, payload)
SELECT 'review-item-seeded', p.id::text, 'review-item-seeded',
       jsonb_build_object(
           'postId', p.id,
           'authorId', p.user_id,
           'authorUsername', u.username,
           'caption', p.caption,
           'mediaKey', p.media_key,
           'createdAtMillis', floor(extract(epoch from p.created_at) * 1000)::bigint,
           'verdict', p.status)::text
FROM posts p
JOIN users u ON u.id = p.user_id
WHERE p.status IN ('FLAGGED', 'REJECTED')
ORDER BY p.id;
