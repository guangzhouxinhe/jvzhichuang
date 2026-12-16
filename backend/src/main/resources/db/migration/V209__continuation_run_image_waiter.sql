create table video_continuation_image_waiter (
    run_id bigint not null,
    storyboard_id bigint not null,
    resource_id bigint not null,
    primary key (run_id,storyboard_id,resource_id),
    key ix_cont_image_waiter_resource (resource_id)
);
