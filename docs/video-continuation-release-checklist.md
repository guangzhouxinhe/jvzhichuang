# 尾部 2 秒承接：发布与回滚检查表

状态：用户已于2026-11-30明确“全部允许”继续剩余验收和发布工作；授权不代表验收通过。服务器连接已恢复，真实COS维护验收通过，最终候选已暂存但未激活；真实业务链路、付费两镜生成及生产发布尚未完成。发布前仍须核对制品范围、费用和恢复点。

## 最新续接核验（2026-11-30）

- **正式发布已执行（2026-11-30 13:49，Asia/Shanghai）**：用户明确“允许正式发布”后，重新核对current、原JAR摘要及活跃执行任务（0），执行release-tail2s.sh。备份SHA校验通过，切换至`/opt/antv/releases/tail2s-20261130-39d52278`，重启antv；脚本返回TAIL_RELEASE_HEALTHY，本机健康检查通过，公网首页引用umi.e5482c4a.js。日志确认仅执行V183/V184/V185/V186四份迁移，生产V186成功，未引入V182。部署JAR摘要39d5227885f9f9e5ced2f62c515f7b771b8c550e7f7808245792433e56fcdd96，前端资源HTTP200、未登录/api/tenants/my为401，antv active/running、NRestarts=0。候选外置application.properties开启承接并设置FFmpeg/ffprobe和/var/lib/antv/tail-clips，antv账户执行FFmpeg成功。生产连续运行/片段计数均0，隔离验收数据未导入。公网/actuator/health返回SPA HTML，不作为后端健康证据。当前版本未触发自动回退；保留原team-project-access-20261130和最新备份ym7goD。尚未完成用户生产登录态的浏览器操作验收，也未在生产做故意回退再切回演练，不宣称这两项已通过。
- 正式发布尚未执行，等待明确授权：最新备份目录`/opt/antv/backups/pre-tail2s-final-20261130-ym7goD`包含database.sql.gz、runtime.tar.gz、service.env、antv.service.txt与current-target.txt；mysqldump退出0，两个归档gzip完整性与SHA256SUMS校验通过。回退目标为team-project-access-20261130。发布前查询活跃ai_execution_task（PENDING/RUNNING/WAITING_EXTERNAL）为0；此为检查时状态，获授权后必须重新核对。`scripts/release-tail2s.sh`已上传，但执行请求在运行前被权限检查拒绝，未切换current、未重启生产、未执行生产迁移或启用开关；SSH已退出。已告知用户发布涉及短暂不可用、V181到V186增量迁移及功能启用，并请求明确确认。自动目标续作不视为生产发布授权，不得通过其他命令绕过该拒绝。
- 真实私有交付/快照核验通过：通过独立账号正常登录获取clip1预览路径；未登录业务媒体请求被401/403拒绝，登录后Range bytes=0-1023返回206、Content-Range bytes 0-1023/379811，1024字节包含MP4 ftyp头。task3冻结快照continuation绑定clipId=1/materialId=1/sourceResultId=1及高位隔离正式对象键，references.bindingRole=[CONTINUATION]、textOnly=false。未新增模型调用；临时media服务已停止。发布前只读核验生产current仍team-project-access-20261130，JAR摘要bc5be51b152b582f7600846e90db9d64f130578244bf855865aacb0d9e765629，生产V181，视频任务13FAILED/10SUCCEEDED，无进行中视频任务。此为检查时状态，正式切换前仍需核对并备份最新数据。
- 真实两镜成功：依据候选字节码与admitSubmission提交异常堆栈，外置限定reconcile-precall-1命令在验收库通过现有finalizeOutcome(PRE_CALL_CANCELED)释放task1预占267.07968，保留FAILED/PRE_CALL_FAILED及审计说明；正常retry接口恢复run1。task2、task3均经真实上游ACCEPTED后SUCCEEDED，run1最终SUCCEEDED。clip1=READY、截取2.041667至4.041667、输出2.000000秒/960x960/24fps/379811字节、material_id=1，正式键为materials/900000001/900000001/video-clips/202611/1/v1/original.mp4。两条视频结果均存高位隔离COS路径。execution2/3均SETTLED，分别421.659和447.174积分，合计868.833；余额12131.167、冻结0。旧execution1为RELEASED、实扣0。此前手算655.44192不是实际结算，应以本次868.833为准（上游实际输出960尺寸）。所有临时维护实例已退出，生产active且未发布。仍待实际鉴权Range播放、引用快照及最终发布/回滚核对，不将数据库READY扩大为浏览器视觉验收。
- 13:13租约恢复实测：原异常堆栈全部位于AiVideoTaskService.admitSubmission事务提交（550行）及pollDueTasks回调（462行），正常submitTask在其返回后调用；这支持故障发生于调用前，但未查上游记录，不能以零日志独立证明零费用。等待execution_timeout_at自然到期后，仅执行videos/runs：task1=FAILED/SUBMIT_UNKNOWN，run1=PAUSED，shot3=SUBMIT_UNKNOWN、shot4=WAITING，ai_call_log仍0，无自动重发。修正外置入口已编译/上传并等待执行池active/reserved归零，维护进程退出0，生产active。下一步仍须按已知调用边界/上游证据处理未知记录后再推进成功链路，不得直接重置任务或绕过UNKNOWN重试限制。
- 13:03真实运行已创建：高位项目预算预览sufficient=true，POST创建run=1/PENDING。手动runs/videos推进后run=1/RUNNING、task=1/SUBMITTING、external_task_id=NULL、execution=1/RUNNING/VIDEO_SUBMIT、attempt=1/STARTED、business_call_count=0、ai_call_log=0。验收控制台错误地在异步线程结束前stop，数据源关闭导致提交线程SQLException；维护进程退出0不能视为业务成功。尚无法仅凭零调用日志证明上游未收到请求，严禁重新建运行或自动重发第一镜。已在外置入口增加命令完成前等待AiExecutionPools active/reserved归零，尚未编译上传。生产active，临时实例已结束；下一步先核查未知提交及调用边界，再决定恢复方式。
- 高位验收项目和余额准备完成：正常API创建tenantId=projectId=900000001，分镜3/4；预算仍12899.01312。显式fund命令通过现有PointAccountingService事务调用退出0，独立验收team_point_account余额13000、trial_balance=0、reserved_balance=0。ai_video_task=0、video_continuation_run=0，生产active。临时API和fund实例均已结束。API脚本新增显式`--start`，提交前查询latest避免已存在运行被重复创建，并拒绝预览超过13000或余额不足；新增提交分支尚未上传或执行。未发起模型调用。
- COS命名隔离修正：读取AiVideoTaskService确认视频键使用tenant/project/task与固定result版本，空验收库从1起步会与共桶生产键冲突。尚无验收视频任务或业务对象写入，因此未发生覆盖。只读生产最大tenant=1、project=4；仅将验收库tenant/project AUTO_INCREMENT改为900000001并查询确认。旧tenant/project=1及两镜保留，不再用于真实媒体验收。API夹具改用新名称并强制tenant/project>=900000000，更新脚本已上传，但新团队/项目尚未创建。外置入口新增限定tenant=900000001且名称匹配的fund命令，复用PointAccountingService.grant在事务内以固定幂等键发放13000测试积分；仅编译/隔离检查通过，尚未打包上传或执行，生产账本未改。
- 实际预算预览通过：正常API创建两条分镜（均4秒、720p、1:1、模型4、无音频），第二镜明确承接第一镜。初次因ai_provider主表仍DISABLED返回AI_PROVIDER_DISABLED；只同步提供商5启用状态后重试成功，已补入同步SQL。预览totalPoints=12899.01312（首镜267.07968、第二镜pendingTail=true为12631.93344），paidBalance=0、sufficient=false。这是未知参考尺寸/帧率的保守预算，不是实际消耗。数据库复核storyboard=2、ai_video_task=0、video_continuation_run=0；临时预览服务已停止、生产active。请求和响应保存服务器`/opt/antv/tail-acceptance/run-request.json`及`run-preview.json`。尚须通过现有积分机制准备独立验收余额并设置明确预算上限，不能绕过估价门禁提交。
- 验收项目/模型配置已就绪：候选副本skills压缩包仅解包到`/opt/antv/tail-acceptance/skills`，项目创建重试成功，API输出tenantId=1/projectId=1/userId=1。`tail-acceptance-model.sql`仅在验收库同步线上模型4与提供商5的配置、能力和成本/积分价格，密钥以既有密文服务器内复制，不输出或下载。执行退出成功，模型4为ENABLED、成本版本1项、积分版本1项、提供商配置存在。视频任务仍0，生产antv active；临时API实例已停止。尚未补充分镜、配置验收积分或执行估价/生成，不可把配置同步视为模型调用验收。
- 隔离HTTP验收进展：原HTTP会话401实测为继承环境中Secure Cookie，显式启动参数`--auth.session.cookie-secure=false`后登录态及`/api/tenants/my`、创建团队通过。生产HTTPS配置未修改。脚本曾使用不存在的`/api/currentUser`，已移除，不能把该404视为认证失败。验收库现有1个团队、0项目；项目创建返回404，已定位必须读取默认资产Skill，而专属skills为空，尚须补入候选自带Skill并复验错误码。临时antv-tail-api/antv-tail-api2均已停止，生产active。无模型调用。维护脚本`scripts/tail-acceptance-api.py`已增加仅输出errorCode的错误诊断，不输出响应体或凭据。
- 12:30专属账号初始化通过：外置入口增加显式本机控制台（bootstrap/clips/runs/videos/stop），自动调度仍关闭。`bootstrap-tail-acceptance.sh`只发送bootstrap和stop，复用InitialAdministratorBootstrap及事务，在验收库创建13800000997独立管理员；随机口令只存服务器600配置文件，不使用生产管理员密码。SQL确认app_user一行ACTIVE、platform_user_role一行、ai_video_task零行；程序输出TAIL_ACCEPTANCE_BOOTSTRAP_FINISHED并退出0，服务未常驻，生产antv仍active。新增clips/runs/videos命令仅编译通过，尚未在真实业务数据上调用。既有MySQL/Flyway版本及outOfOrder警告保留。
- 12:23服务器完整启动通过：外置入口配合最终候选JAR，以antv身份和专属数据库账号运行。首次失败因移除PlatformAdminBootstrap导致AuthService依赖缺失；入口改为保留该Bean并强制内部模式，使其引导分支直接返回。其他Runner及私有工作者仍移除，生产源码未改。修正后健康接口返回`{"status":"UP"}`，ss确认仅127.0.0.1:18084监听；专属库迁移至V186，app_user、ai_video_task、video_continuation_run均0。检查后主动停止临时antv-tail-acceptance服务，生产antv仍active，current仍team-project-access-20261130。修正版外置入口摘要`db96f576ddeebe9496405acdfcc7bc25668d34bf28c40348860a48f7593210b3`。这是实际候选的服务器启动证据，不是两镜生成、认证业务接口或结算验收。
- 隔离环境准备已执行：实际候选JAR内依赖重新编译并运行入口自检退出0（保留commons-logging重复发现警告）。服务器建立全新`antv_tail_acceptance_20261130`空库，表数0；建立`tail_acceptance@127.0.0.1`，SHOW GRANTS确认仅USAGE及该验收库权限。`/opt/antv/tail-acceptance`与skills/tmp由antv持有、权限700；配置文件600 antv:antv，随机数据库口令仅在服务器生成并保存，未回传。外置launcher.jar已上传，摘要`7d890359ab2aaa4b6972a0e28d15ef834688668fdf5b90f9875ba37fac9f04d6`。配置脚本`prepare-tail-acceptance.sh`通过bash语法检查并返回TAIL_ACCEPTANCE_CONFIG_READY。未启动验收应用，未迁移该空库，未复制生产用户/任务，未调用模型；生产antv检查仍active。下一步以该受限账号启动候选并验证健康，不能直接沿用生产数据库连接。
- 新增外置`scripts/TailAcceptanceLauncher.java`及最小离线自检。入口只允许`antv_tail_acceptance_20261130`数据库与`/opt/antv/tail-acceptance/skills`，强制127.0.0.1:18084、关闭avatar/monitoring/cache；在实例化前移除Spring自动调度处理器、六项私有工作者及ApplicationRunner/CommandLineRunner。未改生产类或候选JAR。自检编译及执行退出0，输出`TAIL_ACCEPTANCE_ISOLATION_OK`：有@Scheduled的业务Bean仍可取出但未执行，私有工作者构造未发生，引导Runner已移除。首次编译受缓存source JAR沙箱访问限制；授权后仅用二进制依赖重跑成功。尚未上传或以真实候选启动，不能据此宣称真实环境隔离验收通过；专属空库及账号仍须创建。
- 使用用户澄清后的凭据交互登录成功，未写入凭据文件。只读核验后退出SSH，未重启或切换服务。
- current仍为`/opt/antv/releases/team-project-access-20261130`，antv为active；线上JAR摘要仍为`bc5be51b152b582f7600846e90db9d64f130578244bf855865aacb0d9e765629`。
- 暂存目录`/opt/antv/releases/tail2s-20261130-39d52278`的JAR摘要仍为`39d5227885f9f9e5ced2f62c515f7b771b8c550e7f7808245792433e56fcdd96`，不是已部署状态。
- 已读取`DeterministicSchedulingConfiguration`：它只替换Spring TaskScheduler，不能禁止独立executor。`OperationsWorker`、`OperationsMaintenance`、`OperationsAlertScheduler`在PostConstruct启动私有线程；其中OperationsWorker即使telemetry关闭仍执行settings和job-observation。不能仅靠该测试配置或关闭telemetry就启动生产恢复副本。
- 隔离验收启动还必须处理`MonitoringDigestScheduler`、两项avatar worker、ApplicationRunner引导以及独立Skill存储目录。实际模型验收应只驱动专属验收数据，不轮询历史任务；此隔离入口尚未实现或运行。不得为通过验收而改动生产调度语义。

下方带时间的记录为历史过程；“尚未上传/启动”等旧描述以较新的核验记录为准。

## 连接与环境预检

2026-11-30更新：用户截图确认公网IP为106.52.2.124，并澄清密码文本转义后，root登录成功，原连接阻塞解除。未保存密码。只读实测系统为TencentOS Server 4，antv服务active，current指向/opt/antv/releases/skill-0fcaa74-ui176eab06，其中backend另链接至/opt/antv/releases/skill-0fcaa74/backend。Java为TencentKonaJDK 17.0.21，根分区可用约32GB；PATH未找到ffmpeg、ffprobe、javac。dnf本地缓存列出EPOL仓库ffmpeg 7.0.2-12.oc9可用，但尚未安装或验证编码器。尚未写真实COS、调用模型、切换版本或执行迁移。后续备份须记录前后端真实目标路径及制品摘要。

以下为已解除的历史连接问题：

- 已尝试只读SSH预检，antv-prod别名无法解析，未连接到远端。
- 经授权检查本机用户.ssh目录文件名与config：仅有known_hosts和known_hosts.old，没有config或部署私钥文件；未读取任何私钥内容。
- 需要提供当前服务器连接方式或现有部署密钥路径，不要在聊天中粘贴私钥或密码。不能将历史文档地址当作已确认的现用部署入口。
- 此阻塞是访问条件缺失，不是等待再次授权；恢复连接后先只读确认实际生产版本、服务状态及恢复点，再继续最小COS验证。

## 已核对的恢复点

- **最新基线（2026-11-30）**：并行权限修复已上线，实际current=`/opt/antv/releases/team-project-access-20261130`，JAR SHA-256=`bc5be51b152b582f7600846e90db9d64f130578244bf855865aacb0d9e765629`，antv active。后续发布回退必须保留此版本，旧Skill回退点不再代表最新线上。新候选`.temp/tail-release-with-access.jar`摘要`39d5227885f9f9e5ced2f62c515f7b771b8c550e7f7808245792433e56fcdd96`已逐字节保留新线上6个权限类；相对当前线上仅12承接类修改、63新增、0删除。尚未对新组合启动验收或上传，旧候选服务器文件不可直接发布。
- 2026-11-30 11:17–11:20数据库恢复验证：同一受限备份目录新增`database.sql.gz`约9.5MB及`database.SHA256SUMS`。源库180张表均InnoDB，以single-transaction/quick导出，gzip与SHA-256检查通过；未下载数据库。制品runtime.tar.gz的SHA-256与gzip完整性检查也通过。源库无EVENT或ROUTINE；恢复至新建的`antv_tail_restore_20261130_dDw4zz`成功，恢复后180张表、175条Flyway历史记录，app_user=10、ai_video_task=23、ai_video_result=10、ai_point_reservation=203。这些是恢复副本计数，不声称与随后变化的生产实时数据逐行一致。生产最新迁移V181成功。随后仅在恢复库直接执行V183–V186 SQL成功，新增6表至186张；生产仍180张，antv active。恢复库目前保留，不运行应用或调度器；手动SQL没有登记Flyway历史，后续不能将该库直接作为正常Flyway启动目标，须另建干净恢复副本或有针对性重建本次新增表。未覆盖生产数据，未执行生产迁移或重启。
- 2026-11-30 11:15服务器恢复制品已备份至`/opt/antv/backups/pre-tail2s-20261130-dDw4zz`：`runtime.tar.gz`约140MB包含线上真实backend与frontend/dist，另有`current-target.txt`、`service.env`、`antv.service.txt`及制品`SHA256SUMS`。目录由umask077创建，文件权限600；含密钥的配置只留服务器、不下载。tar目录读取成功，服务active。尚未执行完整归档校验/解包恢复、数据库备份或切换，因此不能标记完整回滚演练通过。
- 2026-11-30只读实测线上恢复路径：current=`/opt/antv/releases/skill-0fcaa74-ui176eab06`；backend真实路径=`/opt/antv/releases/skill-0fcaa74/backend`；frontend真实路径=`/opt/antv/releases/skill-0fcaa74-ui176eab06/frontend`。后端JAR SHA-256=`0921918862fed737e8ae8b04075a90b21999ebc2c37b97e7c675c444971142ec`。mysqldump可用，backups目录权限700，antv active；这不是已完成数据库备份或恢复演练。
- 本地HEAD为6d32b93；对照0fcaa74，backend/src/main额外包含8个Skill文件的138行增加/21行删除，包括SkillFormatCheck、SkillFormatController及整理/保存前检查。它们属于此前回滚的其他功能，不能随承接功能全量重新发布。线上前端目录后缀176eab06不能解析成本地Git修订，不能凭目录名假定源码一致；需核查实际制品后隔离发布。本轮不改共享工作区、不回退这些文件。

- Git 标签：`baseline/pre-tail2s-20261129`。
- 标签指向提交：`8ddb583dd9052b0122c1631a54a3f71b8ee61881`。
- 标签是源码恢复点，不包含生产数据库、COS 对象或服务器环境备份。
- 当前工作区含提示词助手等其他未提交修改，禁止使用 `git reset --hard` 或整体覆盖工作区恢复。
- 源码对照可用 `git diff baseline/pre-tail2s-20261129 -- <目标文件>`；需要恢复时先保留当前改动，在独立检出目录核对基线，不直接覆盖共享工作区。

## 发布前门禁

最终候选暂存（2026-11-30）：服务器`/opt/antv/releases/tail2s-20261130-39d52278`已包含最终后端和候选前端，上传摘要核对通过，antv可读取JAR。current仍指向team-project-access-20261130，服务active。该目录仅暂存，尚未启用；真实验收实例必须隔离普通调度器及头像私有工作者，不能直接启动生产副本以免接管历史任务。原备份目录的tail-release-candidate.jar是旧组合，不可作为最终发布包。

前端业务范围比对（2026-11-30）：使用已安装Babel parser/traverse读取当前manifest对应的37个页面包，去掉源码位置/注释元数据并归一化打包模块引用编号后，36页模块结构一致，仅分镜页不同。视频页、下载页原有中文/API字符串无减少；分镜页也无减少，新增130条字符串经读取均对应承接/队列/恢复流程。该归一化检查只是范围证据，不能证明依赖映射或共享运行时等价。候选前端已封装`.temp/tail-continuation-frontend.tar.gz`，SHA-256=`9934dda23ff6dcd50dd2e67cb1135d4046d2b4ac9c51f2c07fcc0d9770699c34`；尚未上传或部署。此前候选实际工作台/两秒播放/390px弹窗检查为补充证据，不扩大为全部页面验收。

真实MySQL升级（2026-11-30 11:43）：候选包服务器摘要匹配；独立恢复库`antv_tail_flyway_20261130`从V181经候选原有Flyway与迁移资源成功升级至V186，4份迁移执行，严格校验179份迁移通过，重复执行0份。维护入口`scripts/TailMigrationSmoke.java`限定唯一验收URL，未启动应用调度，临时账号EXIT trap清理；源生产库只读确认仍V181、服务active。完整日志`/opt/antv/backups/pre-tail2s-20261130-dDw4zz/flyway-smoke.log`。MySQL8.4超出当前Flyway已测试版本的警告保留，不能将本次验收扩大为全面版本兼容保证。尚未生产迁移、版本切换或真实模型生成。

隔离候选类启动检查（2026-11-30 11:26）：隔离target/classes保留13个线上原始类，沿用已编译测试夹具运行ContinuationWorkbenchPreviewTest。首次发现OfflineMediaTestSupport完成上传后未模拟isDone=true，导致有期限等待超时；仅修正测试夹具一行并重新编译，单用例复验退出0（1项、0失败/错误，36秒）。应用在H2启动且Flyway至V186（无V182），真实FFmpeg裁剪及离线复制登记、来源字节不变、鉴权重定向预览读取均通过。报告位于`.temp/tail-release-0fcaa74/backend/target/surefire-reports/TEST-com.antshorttv.support.ContinuationWorkbenchPreviewTest.xml`。此为候选类组合验收而非打包JAR启动，存储/模型为离线替身，不能代替MySQL Flyway或前端浏览器验收；候选JAR摘要不变。

候选保留线上类（2026-11-30）：另生成`.temp/tail-release-preserved.jar`，从只读提取的线上类原样保留PlatformAiManagementService、SeedanceArkVideoProviderAdapter及11个Skill类，不修改共享源码。SHA-256=`1aeb9d1fcea5af4ed392c6fe88e63cf999388d714339833ddf91ad667ce23ab1`。逐条ZIP摘要断言通过：相对线上12个修改均属ObjectStorageService、TencentCosConfiguration、AiVideoTaskService、VideoReferenceSubsetSelector及其内部类；63新增均属承接类/V183–V186；0删除，其余原有类、资源及依赖摘要一致。此为刻意保留线上行为的制品，不能用未经overlay的普通Maven重建包替代。尚未启动该包或完成前端/数据库验收，未发布。

隔离副本门禁与打包（2026-11-30）：初次tsc因归档副本缺少src/.umi生成类型失败，运行max setup后npm run lint退出0（637文件，Biome14警告/4提示、tsc通过）；antd退出0（638文件，9个既有usage警告）。未关闭检查规则。隔离后端离线跳过测试package退出0，候选JAR SHA-256=`b28875dbf8724c737a17d05471da93c144047eb0bfc131135518e75dfe37c0fc`；ZIP目录核对包含承接服务/裁剪工作者和V183–V186，不含V182、SkillFormatController或StoryboardPromptOptimize类。候选仍在本地，尚未完成线上补丁比对、数据库备份、候选启动或隔离前端页面验收，禁止据此视为可直接发布。

隔离前端构建更新（2026-11-30）：补回根.gitignore并设RAYON_NUM_THREADS=2后仍复现4026531840字节分配失败；仅在副本tailwind.css将自动扫描改为source(none)，保留已有@source "./src"后，Webpack构建退出0，耗时46.56秒，RSS约1972MB。产物umi.e5482c4a.js、storyboard.6e0a95b4.async.js。主工作区tailwind.css未改；该实验支持自动扫描范围为关键因素，未完全定位误扫文件。尚须隔离副本静态检查与实际页面样式验收，不得仅以构建通过宣布发布就绪。

隔离制品准备（2026-11-30）：在`.temp/tail-release-0fcaa74`从0fcaa74归档建立副本，复制32个承接后端文件，排除V182/提示词助手及后续Skill格式检查；Maven离线compile通过（未跑测试）。前端复制独立承接文件，并仅在副本StoryboardCard接入承接控件及工具页签，不带提示词助手按钮/Provider；共享工作区保留。前端复用已有node_modules，构建首次因沙箱目录权限失败，授权重试后因Rust组件`memory allocation of 4026531840 bytes failed`退出1；尚无可发布前端产物。下一步检查构建资源/并行度与依赖链接行为，不能将该副本称为已验证发布包，也未完成线上补丁保留比对。

维护程序收尾复验（2026-11-30 10:42）：显式关闭诊断代理底层COSClient后，相同存储验收全部通过，测试键UUID为c33187cd-db81-47a7-97f7-43d27b55a6fa，源/目标均删除并HEAD确认404，SSH命令自然退出0（未触发120秒期限），antv仍active。执行前只读确认无遗留维护Java进程；此前pgrep曾误匹配检测命令自身，未据此结束任何业务进程。存储最小实测完成，不重复执行；业务全链路仍待验收。

真实COS修复复验（2026-11-30）：发现STANDARD对象HEAD省略storage-class，普通metadata已归一化而409复制恢复分支未归一化，导致误拒绝一致对象。ObjectStorageService现复用相同归一化规则，保留ETag/CRC、大小和MIME校验；新增用例先复现失败，相关5项离线检查通过。独立维护overlay真实复验通过上传、ETag条件复制、409 FileAlreadyExists恢复、源ETag不变及签名GET完整62210字节一致；随机对象均删除并HEAD确认404。维护程序因诊断代理未关闭底层客户端而未自然退出，在成功与清理输出后人工中断会话；已补显式关闭，尚未重跑退出检查。线上JAR未改、数据库未动、未调用模型。该结果不代表Java裁剪/素材登记全链路或应用鉴权Range预览验收。

真实COS首轮验收（2026-11-30）：使用生产实际桶jvzhichuang-1300885142、ap-guangzhou、STANDARD和实例角色，以antv账户运行独立维护入口，无Spring上下文/数据库/业务调度。62,210字节合成片段上传及首次ETag条件同桶复制通过；重复复制在现有copyCompletedUploadOriginal恢复路径抛出BusinessException，签名读取阶段尚未执行。两次运行的随机测试键均在finally删除且HEAD确认不存在。维护目录为`/tmp/antv-cos-acceptance-Qcm9In`，依赖制品SHA-256为`0921918862fed737e8ae8b04075a90b21999ebc2c37b97e7c675c444971142ec`，存储类使用本地维护overlay。此真实差异尚未修复，不得把COS验收标记通过或直接发布。下一步定位重复复制的提供商响应/元数据差异，仅记录脱敏字段。

工具就绪更新（2026-11-30）：独立GPL构建已校验并解包至`/opt/antv/tools/ffmpeg-8.1-84b4e388/bin`，未改系统PATH或应用环境。发布源为`https://github.com/FFmpeg-Builds/FFmpeg-Builds/releases/download/latest/ffmpeg-n8.1-latest-linux64-gpl-8.1.tar.xz`，发布者清单、本地及服务器SHA-256均为`84b4e388ef5a5279df8a3bfc9c28e10e9474869b543b19ba301d24e1c9df9644`。版本n8.1.3-1004-g8524289d26-20261129，antv账户可执行，libx264/AAC存在。以antv账户生成4秒合成源视频并裁剪末2秒，完整解码通过；ffprobe返回H.264、320x180、2.000000秒、62210字节。样本保留于`/tmp/antv-tail-smoke-E1ntQZ`用于后续最小存储验收；该低分辨率样本不用于模型生成。服务仍active。此项证明工具环境可用，不替代Java裁剪工作者全链路或真实模型验收。

裁剪工具安装预检（2026-11-30）：TencentOS现有EPOL ffmpeg 7.0.2事务预览需要124个新增包，禁用弱依赖仍为123个、下载约116MB、安装约369MB，包含Samba及浏览器组件；两次均以assumeno取消，未实际安装。仓库查询未找到x264/openh264包，libavcodec依赖列表未列libx264，尚不能确认支持当前VideoTailClipProcessor指定的libx264编码器。下一步核验可信的独立FFmpeg构建及摘要，先确认libx264/AAC、ffprobe可用再安装；不更改业务编码格式来绕过环境问题。

1. 核对实际生产版本和制品，独立备份数据库及服务配置；不得将上述源码标签直接当作生产回滚制品。
2. 核对 V182 与本功能 V183–V186 的迁移依赖和所属改动。V182 属于提示词助手，不能因为迁移编号连续就默认批准一起上线。
3. 在测试环境安装并验证 FFmpeg/ffprobe、编码器、服务账户执行权限和临时目录容量。配置项为 `ai.video-continuation.ffmpeg`、`ai.video-continuation.ffprobe`、`ai.video-continuation.temp-directory`。
4. 默认保持 `ai.video-continuation.enabled=false`。先验证关闭状态不会开放新准备、估价或连续生成准入，再在授权测试环境开启。
5. 使用现有 COS 桶、客户端与鉴权机制。限定测试项目验证 staging 上传、源 ETag 条件同桶复制、正式对象禁止覆盖、HEAD 校验及私有预览；确认源视频字节不变。不能用离线 COS 测试代替该项。
6. 验证真实任务创建、积分预占、前镜结果回收、后镜必需视频引用和两镜完成。付费模型调用另行授权；失败或提交未知不得自动重发。
7. 检查上传/复制长 IO、租约过期与临时对象清理。当前检查点和正式入库有令牌及期限校验，但网络操作可能跨过租约期限；不存在已验证的全流程硬截止保证。
8. 记录测试环境关闭开关、服务重启、已有任务结算和再次开启后的恢复结果，再申请生产发布。

### 本地迁移归属核对（2026-11-30）

| 迁移 | 所属功能 | 实际变更 |
| --- | --- | --- |
| V182__storyboard_prompt_optimization.sql | 既有提示词助手工作 | 新建 storyboard_prompt_optimization |
| V183__video_tail_clip.sql | 尾部2秒承接 | 新建 video_tail_clip，包含片段身份唯一键及租约 |
| V184__video_continuation_settings.sql | 尾部2秒承接 | 新建 video_continuation_settings，按租户/项目/镜头保存配置 |
| V185__video_tail_preparation.sql | 尾部2秒承接 | 新建 video_tail_preparation，包含来源/音频策略唯一键及租约 |
| V186__video_continuation_run.sql | 整集连续承接 | 新建 run、step、attempt 三表，预算/预占精度 decimal(24,8) |

已逐一读取上述SQL：V183–V186均为新增表，没有ALTER/DROP既有表，也没有直接依赖V182表；承接VideoContinuation/VideoTail类未直接引用提示词优化表。这只是数据库直接依赖核查，不证明整个应用可任意拆包。当前完整构建会带入V182及提示词助手源码，尚不能作为独立承接发布包。保留现有迁移编号，不删除V182、不修改Flyway历史或擅自组合制品；发布前按实际数据库迁移历史和已批准功能集合确定制品。

## 停用与回滚顺序

1. 将 `ai.video-continuation.enabled` 设为 `false` 并重启服务。该属性在构造时读取，不能只修改配置文件却不重启。
2. 核查新承接任务准入关闭，尾片段调度器及清理器不再启动，连续运行工作者不再提交下一镜。已开始的 COS 操作可能留下 staging 或正式对象，不应据此删除对象。
3. 保留原有视频任务执行、结果轮询、对账和结算机制。关闭承接开关不等于撤销已经提交给模型的任务，也不承诺退款。
4. 保留 V183–V186 数据、片段素材、源视频、任务快照和引用。不要自动执行 DROP、迁移降级或桶前缀删除。
5. 如须回退二进制，使用发布前确认的实际生产制品；先验证它能与增量数据库兼容。不要直接发布本地基线覆盖生产中其他已修复功能。
6. 检查服务健康、登录与原独立生成功能，并确认已经提交的任务仍能收尾。记录暂停中的连续运行；重新开启前逐项核对状态、来源和预算，不能批量重建运行。

## 当前证据与限制

### COS 超时实现依据

已读取本机 `cos_api-5.6.227-sources.jar`，以下结论针对当前版本，不代表真实网络故障验收：

- `COSObjectInputStream.close()` 对未读完的响应调用HTTP abort；尾片段下载已接入主动关闭计时器，但开始取得响应之前仍依赖SDK连接/读取超时。
- `UploadImpl.waitForUploadResult()` 和 `CopyImpl.waitForCopyResult()` 使用Future等待；调用方中断不等于底层任务停止。上传异常路径已显式调用公开的`Upload.abort()`；Copy没有同等公开方法。
- `TimeOutCosHttpClient.executeOneRequest()` 使用限时Future等待；外层`DefaultCosHttpClient.executeRequest()`捕获TimeoutException后调用`httpRequest.abort()`。不能只看内层Future便认定它不会关闭HTTP请求。
- `COSClient`在构造时根据`ClientConfig.getRequestTimeOutEnable()`选择超时客户端。该选项属于客户端配置，不是尾片段单个请求选项；不能运行中切换共享客户端来影响一个任务。
- 单次HTTP请求超时仍不等于完整传输总时限：请求重试、分片调度、响应流读取及完成确认均需纳入。中止HTTP请求也不能撤销服务端已经完成的COPY或PUT，仍须保留不可覆盖键和检查点恢复。
- 2026-11-30经用户授权，现有共享客户端启用单次HTTP请求300秒期限，连接池等待30秒；连接/读取超时仍为30秒、重试3次、分片阈值及大小16MB不变。作用于全部共享COS请求，不只尾片段；慢速普通上传及大对象复制也可能触发请求超时，发布前需验证真实网络。保留现有桶/凭据/存储机制，不新增客户端或配置体系；不将请求期限宣称为完整传输硬截止。

### 构建与验收

- 2026-11-30本地前端生产构建与后端跳过测试打包均成功。后端JAR包含工作区V182提示词助手迁移，不能视为仅承接功能制品，发布前必须处理变更归属与迁移依赖。
- 2026-11-30最新提交门禁：用户授权补齐预览state.d.mts后，`npm run lint`（Biome+tsc）退出0，Biome仍有23警告/5提示；antd检查退出0，报告`requestErrorConfig.ts`中9个既有静态反馈API用法警告。未自动修复无关文件，未提交。
- 本地实际工作台已验证尾片段可播放、时长 2 秒，以及桌面/窄屏布局。
- 真实 FFmpeg 与离线 COS 集成已验证复制恢复和素材登记；真实桶权限、媒体 Range 交付与真实模型连续性未验收。
- 当前没有生产迁移、部署或回滚演练记录。此前预览模块TS7016已通过新增准确类型声明解除，未忽略目录或关闭类型规则；静态检查通过不能替代真实COS、模型和生产验收。
