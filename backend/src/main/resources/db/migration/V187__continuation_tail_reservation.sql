create table continuation_tail_reservation (
    tenant_id bigint not null, project_id bigint not null, storyboard_id bigint not null,
    source_result_id bigint not null, keep_audio boolean not null,
    owner_key varchar(160), expires_at timestamp not null, next_check timestamp not null,
    failure varchar(200), ready boolean not null default false,
    primary key(tenant_id,project_id,storyboard_id),
    index idx_tail_reservation_owner(owner_key,expires_at),
    index idx_tail_reservation_due(ready,next_check)
);
