create table storyboard_editor_document (
    tenant_id bigint not null,
    project_id bigint not null,
    document_type varchar(16) not null,
    scope_id bigint not null,
    target_id bigint not null,
    revision int not null default 0,
    document_json longtext not null,
    primary key (tenant_id, project_id, document_type, scope_id, target_id)
);
