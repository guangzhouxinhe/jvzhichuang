create table ai_video_task_snapshot (
  task_id bigint primary key,
  request_snapshot_json longtext not null,
  constraint fk_video_snapshot_task foreign key (task_id) references ai_video_task(id)
);

-- Empty by default. Only affects creation; the task ID determines subsequent reads and writes.
create table ai_video_snapshot_rollout (
  tenant_id bigint not null,
  project_id bigint not null,
  primary key (tenant_id, project_id)
);
