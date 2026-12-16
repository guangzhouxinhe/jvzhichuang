alter table ark_managed_resource add column generation bigint not null default 0;
alter table ark_managed_resource add column operation_token varchar(64) null;
alter table ark_asset_consumer add column resource_generation bigint not null default 0;
alter table asset_visual_variant add column virtual_avatar_resource_id bigint null;
alter table asset_visual_variant add column virtual_avatar_generation bigint null;
alter table virtual_avatar_task add column resource_id bigint null;
alter table virtual_avatar_task add column resource_generation bigint null;
alter table virtual_avatar_task add column resource_scope varchar(128) null;

create table ark_resource_operation (
  operation_token varchar(64) primary key,
  resource_id bigint not null,
  resource_generation bigint not null,
  action varchar(16) not null,
  scope_key varchar(128) not null,
  provider_project varchar(255) not null,
  provider_id varchar(255) null,
  provider_name varchar(128) null,
  status varchar(32) not null,
  error_code varchar(128) null,
  created_at timestamp not null default current_timestamp,
  updated_at timestamp not null default current_timestamp
);
create index idx_ark_operation_resource on ark_resource_operation(resource_id,resource_generation);
