-- The W3C traceparent that was current when the event was written, so the relay can continue that trace when it
-- sends the row later. Null for rows written outside a trace and for rows that existed before this column.
ALTER TABLE outbox_events ADD COLUMN trace_parent VARCHAR(55);
