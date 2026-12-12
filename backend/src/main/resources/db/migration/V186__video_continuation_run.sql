create table video_continuation_run (
    id bigint not null auto_increment primary key,
    tenant_id bigint not null,
    project_id bigint not null,
    episode_no int not null,
    active_slot int null,
    status varchar(24) not null,
    budget_limit decimal(24,8) not null,
    created_by bigint not null,
    created_at timestamp not null,
    updated_at timestamp not null,
    unique key uk_continuation_active (tenant_id,project_id,episode_no,active_slot)
);

create table video_continuation_step (
    run_id bigint not null,
    position_no int not null,
    storyboard_id bigint not null,
    predecessor_storyboard_id bigint null,
    source_result_id bigint null,
    break_before boolean not null,
    keep_audio boolean not null,
    expected_selected_result_id bigint null,
    result_id bigint null,
    task_id bigint null,
    reserved_points decimal(24,8) null,
    snapshot_json longtext not null,
    status varchar(24) not null,
    claim_token varchar(64) null,
    lease_until timestamp null,
    primary key (run_id,position_no),
    unique key uk_continuation_shot (run_id,storyboard_id)
);

create table video_continuation_attempt (
    run_id bigint not null,
    storyboard_id bigint not null,
    task_id bigint not null,
    status varchar(24) not null,
    reserved_points decimal(24,8) not null,
    archived_at timestamp not null,
    primary key (run_id,storyboard_id,task_id)
);
