-- Which copies of the monolith's accounts this service has seen (ADR-0017 step 4). One row per run id, written when the
-- first message of the run arrives, so a consumer that restarts in the middle of a run knows the run was accepted and continues,
-- and a run that was refused or finished is skipped when its messages are delivered again.
--   RUNNING   accepted (the users table was empty), messages are being applied
--   DONE      the end marker arrived and the counts matched; the id sequences were moved past the highest copied id
--   MISMATCH  the end marker arrived and a count differed from what is in the tables (see detail)
--   REFUSED   the users table was not empty when the run started, so nothing of the run was written
CREATE TABLE identity_import_runs (
    run_id VARCHAR(64) PRIMARY KEY,
    state VARCHAR(10) NOT NULL CHECK (state IN ('RUNNING', 'DONE', 'REFUSED', 'MISMATCH')),
    started_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    finished_at TIMESTAMPTZ,
    expected_users BIGINT,
    expected_tokens BIGINT,
    expected_links BIGINT,
    actual_users BIGINT,
    actual_tokens BIGINT,
    actual_links BIGINT,
    detail VARCHAR(500)
);
