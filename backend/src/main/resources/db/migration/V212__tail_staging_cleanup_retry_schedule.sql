ALTER TABLE video_tail_clip ADD COLUMN cleanup_retry_at TIMESTAMP(3) NULL;
CREATE INDEX idx_tail_clip_cleanup_due ON video_tail_clip (status, cleanup_retry_at);
