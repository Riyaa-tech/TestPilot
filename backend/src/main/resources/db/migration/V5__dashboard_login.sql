-- M10: dashboard login with GitHub. Access is copied from GitHub at every login.
ALTER TABLE users ADD COLUMN avatar_url    VARCHAR(512);
ALTER TABLE users ADD COLUMN last_login_at TIMESTAMPTZ;

CREATE INDEX idx_user_repo_access_repo ON user_repo_access (repository_id);
