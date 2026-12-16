alter table video_continuation_step add column tail_clip_id bigint null;
alter table video_continuation_step add column tail_owner_key varchar(160) null;
alter table video_continuation_step add column tail_next_check timestamp null;
alter table video_continuation_step add column tail_claim_token varchar(64) null;
alter table video_continuation_step add column tail_failure varchar(255) null;
create index ix_cont_step_tail_due on video_continuation_step (tail_next_check);
create index ix_cont_step_tail_owner on video_continuation_step (tail_owner_key);
