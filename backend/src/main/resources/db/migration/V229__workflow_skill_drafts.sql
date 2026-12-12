create table workflow_skill_draft (
    scope_tenant_id bigint not null,
    draft_id varchar(64) not null,
    skill_code varchar(128) null,
    template_code varchar(128) null,
    base_revision varchar(128) null,
    name varchar(200) not null,
    description text not null,
    content mediumtext not null,
    revision varchar(64) not null,
    updated_by bigint not null,
    updated_at datetime(6) not null,
    primary key (scope_tenant_id, draft_id)
);
