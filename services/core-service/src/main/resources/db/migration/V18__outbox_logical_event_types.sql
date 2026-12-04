-- payload_type used to hold a Java class name; it now holds the logical event type name from
-- com.instaklon.events.EventTypes. Rows still waiting in the outbox, or set aside, are rewritten so the relay
-- (which rebuilds events by logical name) understands them. Unknown values are left untouched: they were and
-- stay set aside as unrebuildable.
UPDATE outbox_events SET payload_type = 'post-uploaded'
WHERE payload_type = 'com.instaklon.post.event.PostUploadedEvent';

UPDATE outbox_events SET payload_type = 'notification'
WHERE payload_type = 'com.instaklon.notification.event.NotificationEvent';
