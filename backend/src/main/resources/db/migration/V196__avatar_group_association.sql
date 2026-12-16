alter table virtual_avatar_task add column group_resource_id bigint null;
alter table virtual_avatar_task add column group_resource_generation bigint null;
alter table virtual_avatar_task add column group_resource_scope varchar(128) null;
create index idx_avatar_group_resource on virtual_avatar_task(group_resource_id,group_resource_generation);
