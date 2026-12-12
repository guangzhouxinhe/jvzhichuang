CREATE TABLE storyboard_prompt_optimization (
    execution_id BIGINT NOT NULL PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    storyboard_id BIGINT NOT NULL,
    created_by BIGINT NOT NULL,
    candidate LONGTEXT NULL,
    created_at DATETIME NOT NULL,
    INDEX idx_prompt_optimization_scope (tenant_id, project_id, storyboard_id)
);
