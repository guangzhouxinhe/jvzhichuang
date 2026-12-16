ALTER TABLE media_upload_session ADD COLUMN storage_bucket VARCHAR(128) NULL;
ALTER TABLE media_upload_session ADD COLUMN storage_region VARCHAR(64) NULL;
