ALTER TABLE free_canvas_asset
    MODIFY upload_token VARCHAR(200) NULL,
    ADD output_media_id BIGINT NULL,
    ADD favorite BOOLEAN NOT NULL DEFAULT FALSE,
    ADD UNIQUE KEY uk_canvas_output (canvas_id,output_media_id);

ALTER TABLE free_creation ADD canvas_private BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE free_creation f JOIN free_canvas_generation g ON g.creation_id=f.id SET f.canvas_private=TRUE;
