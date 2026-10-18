-- When a refresh token is rotated, remember when and into which token. If the reply with the new token is lost on
-- its way to the browser, the browser retries with the old one: for a short while that retry is answered with the
-- token already issued (instead of being refused), which needs this link.
ALTER TABLE refresh_tokens ADD COLUMN rotated_at TIMESTAMPTZ;
ALTER TABLE refresh_tokens ADD COLUMN replaced_by_id BIGINT REFERENCES refresh_tokens(id);
