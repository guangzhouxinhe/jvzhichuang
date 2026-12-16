alter table project add column lifecycle_version bigint not null default 0;

create table project_asset_cleanup_intent (
  tenant_id bigint not null,
  project_id bigint not null,
  lifecycle_version bigint not null,
  reason varchar(24) not null,
  status varchar(24) not null,
  created_at datetime not null,
  updated_at datetime not null,
  primary key (tenant_id, project_id, lifecycle_version),
  index idx_project_asset_cleanup_pending (status, created_at, tenant_id, project_id)
);
