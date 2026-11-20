-- notification-service takes over the notification reads (ADR-0013, step 3). It already stores every notification sent
-- since it started listening (the shadow), but not the read flags (marking read only ever wrote to this table) and not
-- rows older than its topic. Export every existing notification, once, through the outbox: the service stores the row as
-- it is, read flag and created_at included. Same approach as V13, V20 and V21. Key = recipient, so one user's
-- notifications stay in order.
-- eventId must never be null, and the same row must always get the same one, so a copy that runs twice is harmless: it
-- is the row's own event_id, or for a row from before event ids existed (V16) an id derived from the row id.
INSERT INTO outbox_events (topic, event_key, payload_type, payload)
SELECT 'notification-imports', n.recipient_user_id::text, 'notification-imported',
       jsonb_build_object(
           'eventId', coalesce(n.event_id, md5('monolith-notification-' || n.id)::uuid),
           'recipientUserId', n.recipient_user_id,
           'type', n.type,
           'actorUserId', n.actor_user_id,
           'postId', n.post_id,
           'read', n.read,
           'createdAtMillis', floor(extract(epoch from n.created_at) * 1000)::bigint)::text
FROM notifications n
ORDER BY n.id;
