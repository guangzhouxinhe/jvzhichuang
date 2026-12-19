-- Keep the original review journal and its tenant/reservation index for all scenes.
insert into platform_permission(code,name,resource,action,created_at,updated_at)
values ('PLATFORM_POINT_REVIEW','Review frozen points across tasks','PLATFORM_AI_ACCOUNTING','POINT_REVIEW',now(),now());
insert into platform_role_permission(role_id,permission_id,created_at)
select r.id,p.id,now() from platform_role r join platform_permission p on p.code='PLATFORM_POINT_REVIEW' where r.code='PLATFORM_ADMIN';

create table point_review_start(first_reservation_id bigint primary key);
insert into point_review_start select coalesce(max(id),0)+1 from ai_point_reservation;

create table point_review_job (
 id bigint primary key auto_increment,
 batch_id varchar(36) not null,
 tenant_id bigint not null,
 execution_id bigint not null,
 actor_id bigint null,
 session_id varchar(128) null,
 revision varchar(64) not null,
 action varchar(24) not null,
 note varchar(500) not null,
 status varchar(24) not null,
 message varchar(255) null,
 created_at datetime not null,
 updated_at datetime not null,
 unique key uq_point_review_job(tenant_id,batch_id,execution_id),
 index ix_point_review_queue(status,id),
 index ix_point_review_execution(tenant_id,execution_id,id)
);
