-- Existing team documents keep their original key, contents and revision.
alter table tenant_workflow_skill add column base_code varchar(128) null;
alter table project add column storyboard_team_skill varchar(128) null;
