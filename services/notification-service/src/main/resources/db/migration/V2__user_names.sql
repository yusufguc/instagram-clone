-- This service's copy of (user id, username), built from the compacted user-events topic (ADR-0013, step 2). Read at
-- request time to name the actor of a notification (step 3). No foreign keys: users live in the monolith's database.
CREATE TABLE user_names (
    user_id BIGINT PRIMARY KEY,
    username VARCHAR(255) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
