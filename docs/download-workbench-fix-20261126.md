# 视频工作台下载排查与前端修复

- 项目2四个分镜26/27/28/29已分别选用视频1/2/4/3，整集成片版本1存在。
- 线上下载任务：15:35:45成片、15:35:46分镜均READY；15:35:47全部分镜任务含4文件，FAILED，COS上传返回403 AccessDenied。清理下载文件同样返回403。
- 工作台路由layout:false，全局SidebarAccount中的DownloadCenterEntry没有挂载，因此创建任务事件无人显示提示，也无入口。复用该组件加入工作台顶部，恢复提示及下载中心导航。
- 回归测试先复现无提示失败，再通过；工作台及下载相关33项测试通过。npm run lint、antd检查、生产构建通过；保留既有14条Biome警告/4条提示及9条antd警告。
- 发布目录：/opt/antv/releases/20261126-download-feedback/frontend；原前端/opt/antv/releases/20261126-video-ui-fixes/frontend保留。备份/opt/antv/backups/frontend-download-20261126/frontend-before.tar.gz已gzip校验。旧哈希资源保留。后端未重启，业务数据未修改。
- 发布包SHA256：27a67f104ba6b3f0c8cf9f4ac19afe36b4adc6f20b8d9e03921973f6c79706a6；公网首页SHA256：c3d4adba604d26a09cdf62f69f8c6dd506615e9684e731e7dafacce1124e94b4。
- 批量下载尚未修复：当前实例角色XinheAssetsCVMRole无法读取桶策略（403），也无cam:ListAttachedRolePolicies权限。需要云管理员核对antv-1418200553桶download-archives/*范围的PutObject、分片上传/完成及DeleteObject权限，以及桶策略显式拒绝；保留现有读取、复制和签名下载权限。不能仅凭403确定具体是哪条策略。未扩大云权限、未修改桶策略。
- 前端操作：刷新工作台，点击下载后通过成功提示“查看任务”或顶部“下载中心”进入列表，READY任务点击下载；失败批量任务须待云权限修复后重试。未完成登录态浏览器下载验收。

## 16:05 授权生效复核与更正

- 之前依据代码默认值记录的antv-1418200553不是线上桶，诊断目标有误。已读取线上非敏感配置，实际桶为jvzhichuang-1300885142，ap-guangzhou，STANDARD，COS直出。
- CAM确认XinheAssetsCVMRole已于2026-11-26 16:00:28附加AdministratorAccess。
- 实际桶读取策略返回404 Policy Not found；不是之前错误桶的403。
- 新进程使用实例角色凭证，在download-archives/diagnostics/随机路径完成PUT和DELETE。
- 读取项目2已选用的4个原视频，生成41,391,255字节ZIP，用TransferManager上传成功并删除诊断对象。本地临时ZIP清理完毕；未修改用户任务或媒体。
- 正在运行的antv自16:01起无对象存储删除失败记录；失败任务待清理数量为0。表明应用清理链路也已恢复，无需重启。
- 旧FAILED任务不会自动变为READY，需在下载中心点击重新生成。尚未在用户登录态执行重试及最终浏览器保存验证。
