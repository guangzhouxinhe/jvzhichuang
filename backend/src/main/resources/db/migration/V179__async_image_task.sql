-- One durable submission per execution; retries must never create another paid upstream task.
create table ai_async_image_task (
    execution_id bigint primary key,
    attempt_id bigint not null,
    status varchar(24) not null,
    origin varchar(512) not null,
    key_cipher text not null,
    model_id bigint not null,
    provider_id bigint not null,
    provider_code varchar(64) not null,
    model_code varchar(128) not null,
    source_bucket varchar(128) not null,
    source_region varchar(64) not null,
    source_prefix varchar(256) not null,
    task_id varchar(64),
    expires_at timestamp null,
    next_poll_at timestamp null,
    result_json text,
    call_log_id bigint,
    error_message varchar(1000),
    created_at timestamp not null default current_timestamp,
    updated_at timestamp not null default current_timestamp
);
