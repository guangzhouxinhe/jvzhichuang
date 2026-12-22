create table project_member_ai (
    tenant_id bigint not null,
    project_id bigint not null,
    user_id bigint not null,
    text_model_id bigint,
    image_model_id bigint,
    video_model_id bigint,
    audio_model_id bigint,
    skill varchar(255),
    primary key (tenant_id, project_id, user_id)
);

create table storyboard_operation_snapshot (
    operation_id bigint primary key,
    plan_json longtext not null
);

alter table ai_voice_task add column requested_model_id bigint null;
