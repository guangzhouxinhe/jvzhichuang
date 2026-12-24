alter table ai_image_task add column gpt_resolution varchar(12);
alter table asset_image_batch add column gpt_resolution varchar(12);
alter table asset_image_batch add column gpt_quality varchar(12);

create table user_asset_image_settings (
    user_id bigint primary key,
    model_id bigint,
    aspect_ratio varchar(12) not null,
    resolution varchar(12) not null,
    quality varchar(12) not null
);
