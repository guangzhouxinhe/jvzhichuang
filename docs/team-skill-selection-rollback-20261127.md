# 团队方案上线与回滚

本地基线 `rollback/team-skill-before-20261127`。这是源码版本，不是线上数据库或服务器备份。

上线前备份数据库、当前前后端发布物及部署配置。V180 只新增列，不改旧团队正文、修订、项目或任务快照。以前按团队隐式生效的规则，上线后需在项目中主动选择；可通过下列只读查询列出需要复核的项目：

```sql
select p.id, p.name, t.skill_code from project p join tenant_workflow_skill t
  on t.tenant_id=p.tenant_id and t.skill_code in (
    coalesce(p.asset_extraction_skill_code,'short-drama-asset-recognition-framework'),
    case p.storyboard_skill_version when 'V2' then 'short-drama-storyboard-production-v2' else 'short-drama-storyboard-production' end)
where p.deleted_at is null;
```

本地源码回退用 `git revert <本次功能提交>`，不要重置整个工作区。若已上线，先停写、排空任务、备份更新后的数据。旧后端不识别 `team:` 资产方案值，须先用新版把这些项目切回对应系统模板，保留项目选择映射，再协调回切旧前端和后端。若需完整恢复发布前状态，使用上线前数据库备份和匹配的旧发布物，先处理上线后的业务写入。不要手动删除 Flyway 历史记录。
