CREATE TABLE free_canvas_project (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL,
    owner_id BIGINT NOT NULL,
    name VARCHAR(150) NOT NULL,
    description TEXT,
    start_date DATE,
    end_date DATE,
    cover_id BIGINT,
    revision BIGINT NOT NULL DEFAULT 0,
    node_count INT NOT NULL DEFAULT 0,
    document JSON NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    deleted_at DATETIME(3),
    INDEX ix_canvas_owner (tenant_id,owner_id,deleted_at,updated_at)
);

CREATE TABLE free_canvas_asset (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    canvas_id BIGINT NOT NULL,
    upload_token VARCHAR(200) NOT NULL,
    kind VARCHAR(8) NOT NULL,
    name VARCHAR(255) NOT NULL,
    object_key VARCHAR(1024) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_canvas_upload (canvas_id,upload_token),
    FOREIGN KEY (canvas_id) REFERENCES free_canvas_project(id)
);

CREATE TABLE free_canvas_version (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    canvas_id BIGINT NOT NULL,
    name VARCHAR(150),
    document JSON NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    INDEX ix_canvas_version (canvas_id,id),
    FOREIGN KEY (canvas_id) REFERENCES free_canvas_project(id)
);

CREATE TABLE free_canvas_generation (
    creation_id BIGINT PRIMARY KEY,
    canvas_id BIGINT NOT NULL,
    node_id VARCHAR(128) NOT NULL,
    INDEX ix_canvas_run (canvas_id,node_id),
    FOREIGN KEY (canvas_id) REFERENCES free_canvas_project(id)
);
