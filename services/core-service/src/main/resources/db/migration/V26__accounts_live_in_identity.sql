-- ADR-0017 step 5: accounts live in identity-service, which has had them (and every refresh token) since the switch of step 4.
-- core keeps only the social profile of a user: id, username, is_private, created_at. Role and email come from the access token.
--
-- This is the point of no return of ADR-0017: until now the monolith's copy of the credentials made a rollback to the
-- monolith's own sign-in possible; once these columns and the table are dropped there is no way back.
--
-- Postgres drops, with the column, the unique index on email and the CHECK on role (they involve only that column).
DROP TABLE refresh_tokens;
ALTER TABLE users DROP COLUMN email, DROP COLUMN password_hash, DROP COLUMN role;
