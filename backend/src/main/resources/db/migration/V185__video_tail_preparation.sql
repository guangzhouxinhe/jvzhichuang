create table video_tail_preparation (
    id bigint not null auto_increment primary key,
    tenant_id bigint not null,
    project_id bigint not null,
    storyboard_id bigint not null,
    source_result_id bigint not null,
    keep_audio boolean not null,
    status varchar(24) not null,
    clip_id bigint null,
    claim_token varchar(64) null,
    lease_until timestamp null,
    error_message varchar(1000) null,
    created_by bigint not null,
    created_at timestamp not null,
    updated_at timestamp not null,
    unique key uk_tail_preparation (tenant_id,project_id,storyboard_id,source_result_id,keep_audio),
    index idx_tail_preparation_work (status,lease_until)
);
