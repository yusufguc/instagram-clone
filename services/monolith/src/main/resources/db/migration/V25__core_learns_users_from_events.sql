-- ADR-0017 step 3: the social side no longer owns accounts. A user it learns of from user-events has a username and nothing
-- else (credentials live in identity-service), and a user may act before the event arrives, so nothing may reference users(id).
ALTER TABLE users ALTER COLUMN email DROP NOT NULL;
ALTER TABLE users ALTER COLUMN password_hash DROP NOT NULL;

ALTER TABLE posts DROP CONSTRAINT posts_user_id_fkey;
ALTER TABLE follows DROP CONSTRAINT follows_follower_id_fkey;
ALTER TABLE follows DROP CONSTRAINT follows_followee_id_fkey;
ALTER TABLE likes DROP CONSTRAINT likes_user_id_fkey;
ALTER TABLE comments DROP CONSTRAINT comments_user_id_fkey;
ALTER TABLE moderation_decisions DROP CONSTRAINT moderation_decisions_admin_user_id_fkey;
-- Kept: refresh_tokens.user_id (the table goes away in step 5) and the archived notifications table.
