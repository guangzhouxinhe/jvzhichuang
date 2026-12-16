create index idx_ark_consumer_video_resource on ark_asset_consumer(video_task_id,resource_id);
create index idx_ark_consumer_recovery_resource on ark_asset_consumer(recovery_id,resource_id);
create index idx_ark_consumer_creation_resource on ark_asset_consumer(free_creation_id,resource_id);
alter table free_creation add column provider_result_pending int generated always as (
    case when provider_started_at is not null and provider_result_json is null then 1 else null end
);
create index idx_free_creation_provider_result_pending on free_creation(provider_result_pending);
