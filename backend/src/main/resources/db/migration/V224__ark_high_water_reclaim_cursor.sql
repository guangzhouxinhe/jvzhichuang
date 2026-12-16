alter table ark_asset_scope add column asset_reclaim_id bigint null;
alter table ark_asset_scope add column asset_reclaim_priority int null;
alter table ark_asset_scope add column asset_reclaim_used_at timestamp null;
alter table ark_asset_scope add column group_reclaim_id bigint null;
alter table ark_asset_scope add column group_reclaim_priority int null;
alter table ark_asset_scope add column group_reclaim_used_at timestamp null;
