-- Transfer only explicitly granted team roles. A role with both grants keeps its existing binding.
insert into permission(code,name,type,resource,action,created_at,updated_at)
select 'MENU:TENANT_WORKFLOW_SKILLS_MANAGE','维护团队 Skill（增删改查）','MENU','MENU_MODEL_MANAGEMENT','TENANT_WORKFLOW_SKILLS_MANAGE',current_timestamp,current_timestamp
where not exists (select 1 from permission where code='MENU:TENANT_WORKFLOW_SKILLS_MANAGE');

insert into role_permission(role_id,permission_id,created_at)
select rp.role_id,m.id,rp.created_at from role_permission rp
join permission v on v.id=rp.permission_id and v.code='MENU:TENANT_WORKFLOW_SKILLS'
join permission m on m.code='MENU:TENANT_WORKFLOW_SKILLS_MANAGE'
left join role_permission existing on existing.role_id=rp.role_id and existing.permission_id=m.id
where existing.id is null;

delete from role_permission where permission_id in (select id from permission where code='MENU:TENANT_WORKFLOW_SKILLS');
delete from permission where code='MENU:TENANT_WORKFLOW_SKILLS';
