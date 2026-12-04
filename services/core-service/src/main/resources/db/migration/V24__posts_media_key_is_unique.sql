-- One photo belongs to one post (ADR-0014, step 2). The app already behaves this way: MediaService.upload generates a
-- fresh UUID key for every upload. media-service keys its media_objects table on media_key and stores one post id per
-- key, so a second post with the same key would silently take over the first one's row. Two hand-made test posts once
-- shared a key; this makes "one photo, one post" a rule of the database instead of a habit.
-- Nothing is deleted or rewritten: if duplicates exist, creating the index fails, on purpose, and someone must look.
-- A post without a photo (media_key IS NULL) is not constrained.
CREATE UNIQUE INDEX idx_posts_media_key_unique ON posts (media_key) WHERE media_key IS NOT NULL;
