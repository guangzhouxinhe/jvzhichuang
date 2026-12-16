CREATE INDEX idx_avatar_recovery_wait_backlog ON seedance_avatar_recovery (status, wait_reason, wait_started_at);
