alter table ark_asset_scope add column tail_cleanup_id bigint not null default 0;
create index idx_ark_resource_scope_type_id on ark_managed_resource (scope_key, resource_type, id);
