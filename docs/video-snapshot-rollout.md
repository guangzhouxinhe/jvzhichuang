# 分镜视频请求快照灰度与全量

V244.4 仅新增 `ai_video_task_snapshot` 和 `ai_video_snapshot_rollout`，历史任务不迁移。主表仍保存任务、执行权、提示词和计费关联。独立快照由 `task_id` 唯一关联父任务，沿用父任务的租户与项目。禁止按日志日期清理业务快照。自由创作和人像恢复准备表不拆。

按发布手册核对所有执行进程都已支持新表，确认无旧进程、查单脚本或外置 worker 只读旧列，先以空名单验证旧任务。仅在确定首批项目后绑定下列参数，用剧小助库执行。先复核项目归属；留存变更时间、执行人、行数和发布回执。

全量开关：仅在所有实例已识别保留键 `(0,0)` 时使用。该键只决定新任务的快照存放位置，覆盖所有租户和未来项目，不授予任何读取权限。保留原灰度行 `(1,30)`。全量期开关优先，删除单个项目行不能排除该项目。以下两条分开执行：

```sql
-- 开启全量（仅执行这一条）
insert into ai_video_snapshot_rollout(tenant_id,project_id) values(0,0);
-- 回到原项目名单（仅回退时执行）
delete from ai_video_snapshot_rollout where tenant_id=0 and project_id=0;
```

切换前记录任务水位，按实际创建事务核对临界任务。全量后按租户和项目统计新任务，不限定原灰度项目；只对需要快照的模型检查缺失。不得回退到不支持独立快照的程序。

```sql
select tenant_id,project_id from ai_video_snapshot_rollout;
select max(id) as watermark from ai_video_task;
insert into ai_video_snapshot_rollout(tenant_id,project_id)
select tenant_id,id from project where tenant_id=:tenant and id=:project and deleted_at is null;
```

仅决定创建时的位置，覆盖关联重试。以正常业务验证，不要主动重提。按水位检查新任务（仅适用于本次生成快照的模型），`missing` 和 `both_present` 必须为零：

```sql
select t.provider_code,t.status,count(*) tasks,count(s.task_id) split_count,
  sum(coalesce(length(s.request_snapshot_json),length(t.request_snapshot_json),0)=0) missing,
  sum(s.task_id is not null and t.request_snapshot_json is not null) both_present
from ai_video_task t left join ai_video_task_snapshot s on s.task_id=t.id
where t.tenant_id=:tenant and t.project_id=:project and t.id>:watermark
group by t.provider_code,t.status;
```

每批至少一个完整业务周期和 100 次相关轮询。检查提交及查单次数、参考音频、关联重试、结果、积分冻结和最终结算，按同负载统计任务和快照表的合计 binlog。目标为每百次视频轮询下降至少 60%，样本不足或有差异就停放量。全量后第七天复核。日志 `Missing video request snapshot` 需排查对应任务，不能补 `{}` 或自动重提。

回退：只移除目标项目的开关，核对影响行数和后续新任务。已开始的事务可能仍按原决定提交。已有独立快照继续读写；出现过拆分写入后禁止回到不认识新表的程序，禁止删表或清空旧列。发布失败且从未放量、两表都为空时，按发布手册持锁复查后可回原版本，保留新增表。

```sql
delete from ai_video_snapshot_rollout where tenant_id=:tenant and project_id=:project;
```

2026-12-20 隔离 MySQL 8.4.13 ROW/FULL 基准：实际任务表结构，模拟约 31 KB JSON、3,450 字节提示词和 3,300 字节编译提示词。单任务 100 次模拟轮询，每次 2 次任务行更新、1 次独立快照查询。旧/新两组创建事务分别为 38,501/38,621 字节，轮询为 15,330,149/2,835,549 字节，终态更新为 76,647/14,174 字节。仅为 SQL 路径样本，未包含真实上游、账单及其他表，不代表线上整库降幅。
