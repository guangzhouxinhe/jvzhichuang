CREATE TABLE storyboard_prompt_version (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    storyboard_id BIGINT NOT NULL,
    execution_id BIGINT UNIQUE,
    parent_id BIGINT,
    kind VARCHAR(16) NOT NULL,
    created_by BIGINT NOT NULL,
    created_at DATETIME NOT NULL,
    instruction TEXT NOT NULL,
    initial_json LONGTEXT NOT NULL,
    result_json LONGTEXT NOT NULL,
    INDEX idx_prompt_version_scope (tenant_id, project_id, storyboard_id, id)
);
