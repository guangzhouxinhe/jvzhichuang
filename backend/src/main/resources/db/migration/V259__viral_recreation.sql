alter table video_decomposition_batch add column recreation boolean not null default false;
alter table video_decomposition_episode add column recreation boolean not null default false;

-- The episode owns verified source metadata, analysis state and retry history.
create table viral_recreation_task (
  id bigint primary key,
  tenant_id bigint not null,
  project_id bigint not null,
  created_by bigint not null,
  request_id varchar(64) not null,
  text_model_id bigint not null,
  image_model_id bigint not null,
  video_model_id bigint not null,
  imported_episode_no int,
  export_status varchar(16),
  export_token varchar(36),
  export_updated_at datetime,
  export_key varchar(1000),
  export_error varchar(250),
  index ix_recreation_export(export_status,export_updated_at),
  unique key uk_recreation_request (tenant_id,project_id,created_by,request_id),
  index ix_recreation_project (tenant_id,project_id,id)
);
create table viral_recreation_shot (
  tenant_id bigint not null,
  project_id bigint not null,
  task_id bigint not null,
  shot_no int not null,
  start_ms int not null,
  end_ms int not null,
  observation text not null,
  prompt text not null,
  dialogue text not null,
  product_id bigint,
  sku_id bigint,
  sku_version bigint,
  views_snapshot_json text,
  storyboard_id bigint,
  video_task_id bigint,
  primary key (tenant_id,project_id,task_id,shot_no),
  unique key uk_recreation_board (storyboard_id)
);
