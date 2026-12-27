-- The worker now looks for due deliveries across all subscribers, so the subscriber no longer comes first.
DROP INDEX deliveries_queue;
CREATE INDEX deliveries_queue ON deliveries (next_attempt_at) WHERE status = 'pending';
