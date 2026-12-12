create table storyboard_run_member (
 tenant_id bigint not null,
 project_id bigint not null,
 episode_id bigint not null,
 run_id bigint not null,
 storyboard_id bigint not null,
 created_at datetime not null,
 primary key (run_id,storyboard_id)
);
