create table script_settlement_review_action (
  id bigint primary key auto_increment,
  tenant_id bigint not null,
  reservation_id bigint not null,
  actor_id bigint null,
  outcome varchar(32) not null,
  reason text not null,
  created_at datetime not null,
  index idx_script_settlement_review_action (tenant_id, reservation_id, id)
);

insert into platform_permission (code, name, resource, action, created_at, updated_at)
values ('PLATFORM_SCRIPT_SETTLEMENT_REVIEW', 'Review script analysis settlements',
        'PLATFORM_AI_ACCOUNTING', 'REVIEW', now(), now());

insert into platform_role_permission (role_id, permission_id, created_at)
select r.id, p.id, now() from platform_role r
join platform_permission p on p.code='PLATFORM_SCRIPT_SETTLEMENT_REVIEW'
where r.code='PLATFORM_ADMIN';

-- Freeze the rollout boundary once, including across service restarts.
create table script_settlement_review_start (first_reservation_id bigint primary key);
insert into script_settlement_review_start select coalesce(max(id),0)+1 from ai_point_reservation;
