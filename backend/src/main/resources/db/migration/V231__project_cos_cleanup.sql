create table project_cos_cleanup (
    id bigint not null auto_increment primary key,
    tenant_id bigint not null,
    project_id bigint not null,
    lifecycle_version bigint not null,
    object_key varchar(512) not null,
    original_key varchar(512) not null,
    result_route varchar(32) not null,
    result_id bigint not null,
    storage_profile varchar(64) not null,
    next_attempt_at datetime null,
    completed_at datetime null,
    retained_at datetime null,
    unique (project_id, object_key),
    index idx_project_cos_cleanup_result (project_id, result_route, result_id),
    index idx_project_cos_cleanup_family (project_id, original_key, completed_at),
    index idx_project_cos_cleanup_due (next_attempt_at, id)
);
