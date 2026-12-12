create table video_continuation_settings (
    tenant_id bigint not null,
    project_id bigint not null,
    storyboard_id bigint not null,
    enabled boolean not null,
    source_result_id bigint null,
    keep_audio boolean not null,
    updated_at timestamp not null,
    primary key (tenant_id, project_id, storyboard_id)
);
