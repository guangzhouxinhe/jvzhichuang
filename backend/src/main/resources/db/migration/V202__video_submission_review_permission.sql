insert into platform_permission(code,name,resource,action,created_at,updated_at)
values ('PLATFORM_OPERATIONS_VIDEO_SUBMISSION_REVIEW','Review unknown video submissions','PLATFORM_OPERATIONS','VIDEO_SUBMISSION_REVIEW',current_timestamp,current_timestamp);

insert into platform_role_permission(role_id,permission_id,created_at)
select r.id,p.id,current_timestamp from platform_role r join platform_permission p
  on p.code='PLATFORM_OPERATIONS_VIDEO_SUBMISSION_REVIEW' where r.code='PLATFORM_ADMIN';
