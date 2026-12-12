alter table ai_async_image_task modify column task_id varchar(132) null;
set @agcloud_copy_migration = if(exists (
    select 1 from information_schema.columns where table_schema = database()
        and table_name = 'async_image_copy_evidence' and column_name = 'source_task_id'
), 'alter table async_image_copy_evidence modify column source_task_id varchar(132) not null', 'select 1');
prepare agcloud_copy_ddl from @agcloud_copy_migration;
execute agcloud_copy_ddl;
deallocate prepare agcloud_copy_ddl;
alter table ai_execution_attempt modify column provider_request_id varchar(132) null;
alter table ai_call_log modify column provider_request_id varchar(132) null;
