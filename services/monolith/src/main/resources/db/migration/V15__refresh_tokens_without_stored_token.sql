-- A refresh token used to be stored as plain text: anyone with a copy of this table held every session. It is now
-- built from the row and a secret only the server knows (RefreshTokenCodec), and only a random nonce is stored.
-- Tokens issued before cannot be recognised any more, so every existing session ends once and users sign in again.
DELETE FROM refresh_tokens;
ALTER TABLE refresh_tokens DROP COLUMN token;
ALTER TABLE refresh_tokens ADD COLUMN nonce VARCHAR(64) NOT NULL;

-- The cleanup job looks at both ends of a token's life.
CREATE INDEX idx_refresh_tokens_expires_at ON refresh_tokens (expires_at);
CREATE INDEX idx_refresh_tokens_rotated_at ON refresh_tokens (rotated_at) WHERE rotated_at IS NOT NULL;
