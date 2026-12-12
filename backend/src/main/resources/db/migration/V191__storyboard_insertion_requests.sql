create table storyboard_insertion_request (
  tenant_id bigint not null,
  project_id bigint not null,
  user_id bigint not null,
  request_key varchar(128) not null,
  request_hash varchar(64) not null,
  storyboard_id bigint not null,
  episode_no int not null,
  shot_no int not null,
  position_index int not null,
  created_at datetime not null,
  primary key (tenant_id, project_id, user_id, request_key)
);
