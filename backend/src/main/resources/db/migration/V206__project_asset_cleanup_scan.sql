alter table project_asset_cleanup_intent add column scan_cursor bigint not null default 0;
alter table project_asset_cleanup_intent add column next_scan_at datetime null;
create index idx_project_asset_cleanup_due on project_asset_cleanup_intent(status, next_scan_at, tenant_id, project_id);
create index idx_ark_resource_project_scan on ark_managed_resource(scope_key, tenant_id, project_id, id);
