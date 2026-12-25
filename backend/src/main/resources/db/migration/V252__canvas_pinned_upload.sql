ALTER TABLE free_canvas_asset
    ADD content_type VARCHAR(128),
    ADD verified_size BIGINT,
    ADD etag VARCHAR(160);
