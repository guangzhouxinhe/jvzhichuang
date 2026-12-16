ALTER TABLE seedance_avatar_recovery ADD COLUMN wait_reason VARCHAR(32) NULL;
ALTER TABLE seedance_avatar_recovery ADD COLUMN wait_started_at DATETIME NULL;
