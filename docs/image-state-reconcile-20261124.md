# 历史生图状态同步（2026-11-24）

用户刷新后项目2仍显示3个角色生成中。只读核对：执行21/37/47均FAILED；图片任务4/5/6仍RUNNING；形态23/24/36仍GENERATING，且current_image_result_id为空。

备份两张业务表到 /opt/antv/backups/before-image-state-reconcile-20261124.sql.gz，gzip通过。事务内精确按上述ID、项目、形态当前generation_task_id与图片target_id、执行FAILED状态联合约束，将3个形态及3个图片任务同步FAILED并复制原错误。实际影响各3行；复核均FAILED。未重试、未改积分、未清除原图或结果。

这是历史数据纠正，尚不代表后续所有失败路径的状态同步缺陷已通过代码修复。COS存储校验修复已另行上线96ad7f2。原图恢复与新任务全链路验证仍待完成。

后续新任务7/执行70/形态23再次发生状态未同步。执行已越过元数据校验，实际错误为COS PicBucketUnBinded（Pic processing service is not activated）。备份before-image7-reconcile-20261124.sql.gz并gzip验证后，按当前task关联和执行FAILED约束同步图片任务及形态各1行，保留真实错误。未重试。需核对目标桶的图片处理绑定，并修复通用失败状态同步路径。
