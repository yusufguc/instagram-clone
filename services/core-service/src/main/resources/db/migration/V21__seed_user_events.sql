-- notification-service keeps its own copy of (user id, username) (ADR-0013), built from the compacted user-events topic.
-- Registration publishes the event for every user created from now on; this publishes the one for every user that exists
-- now, so the copy starts complete. Same approach as V13 and V20. Flyway runs it once; if it ever ran twice the topic
-- would hold two identical messages per user, which compaction removes and the consumer's upsert does not mind.
INSERT INTO outbox_events (topic, event_key, payload_type, payload)
SELECT 'user-events', u.id::text, 'user',
       jsonb_build_object('userId', u.id, 'username', u.username)::text
FROM users u
ORDER BY u.id;
