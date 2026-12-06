-- Usernames and emails are unique regardless of case: "QA_A" and "qa_a" are one name, "A@x.com" and "a@x.com" one address.
--
-- The case-sensitive UNIQUE constraints from V1 stay: they are redundant now but harmless, and keeping them leaves the
-- constraint names the service already knows. The new indexes are what refuse a case-variant, and the service maps
-- both kinds of violation to 409.
--
-- If the database already holds two rows that differ only in case, creating a unique index fails and so does this
-- migration. That is deliberate: which of two accounts survives is a decision for a person, so nothing is merged or
-- deleted here. (A fresh development or test database never has such rows.)
CREATE UNIQUE INDEX users_username_lower_key ON users (lower(username));
CREATE UNIQUE INDEX users_email_lower_key ON users (lower(email));

-- The service stores emails trimmed and lower-cased and compares them that way; bring older rows to the same form.
-- Rows differing only in case cannot collide here (the index above proved it); one differing only in a stray space
-- would hit the V1 constraint and fail the migration loudly, like a case duplicate.
UPDATE users SET email = lower(btrim(email)) WHERE email <> lower(btrim(email));
