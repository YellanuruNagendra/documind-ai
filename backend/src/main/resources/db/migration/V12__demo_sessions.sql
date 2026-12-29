-- Marks sessions issued through the passwordless demo sign-in so the
-- read-only demo boundary survives access-token refresh. Ordinary
-- password sessions for the same account (used by the seed script
-- operator) are unaffected.
ALTER TABLE auth_sessions ADD COLUMN demo boolean NOT NULL DEFAULT false;
