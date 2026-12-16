ALTER TABLE download_task ADD COLUMN cleanup_retry_at TIMESTAMP(3) NULL;
CREATE INDEX idx_download_cleanup_due ON download_task (file_deleted_at, cleanup_retry_at, created_at, id);
