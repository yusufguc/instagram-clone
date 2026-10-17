-- Before the outbox, a "post uploaded" event could be lost (Kafka down, or the request failing after the post
-- was saved), leaving the post PENDING for ever. Queue the event again for every post still waiting; a post whose
-- event was in fact on its way just sees it twice, and the moderation consumer ignores a post that is no longer PENDING.
INSERT INTO outbox_events (topic, event_key, payload_type, payload)
SELECT 'post-uploaded', id::text, 'com.instaklon.post.event.PostUploadedEvent', '{"postId":' || id || '}'
FROM posts
WHERE status = 'PENDING'
ORDER BY id;
