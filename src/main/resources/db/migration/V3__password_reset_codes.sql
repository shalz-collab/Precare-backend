-- Password reset uses short codes typed on the phone (6 digits) instead of long tokens.
-- Short codes are guessable, so wrong guesses are counted and the code dies after a few.
ALTER TABLE password_reset_tokens ADD COLUMN attempts INTEGER NOT NULL DEFAULT 0;
CREATE INDEX idx_password_reset_tokens_user ON password_reset_tokens (user_id, created_at);
