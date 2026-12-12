# 本轮验证记录

日期：2026-12-01，Asia/Shanghai。

## 实际执行

1. 阅读当前工作区各动态入库直接调用方及间接来源/消费者，核对Pool、客户端、手动任务、分镜、自由创作、承接、项目状态、源文件与前端呈现。
2. 检查当前dirty tree，保留全部已有业务改动；本轮写入范围仅本目录文档。
3. 规划文件原生格式验证通过：5 phases。
   文档覆盖检查通过：12个模块、6个规划阶段、39个唯一验收编号；63处完整/简写源码行号均存在，文档链接可解析。源码行号存在性检查之外，人工交叉核对了归档权限链及run冻结/提交链。
4. 运行以下既有测试（JDK 17、本地Maven、离线依赖、H2/mock或本地HTTP stub）：

```powershell
$env:JAVA_HOME='C:/Program Files/Java/jdk-17'
& ./.temp/tools/apache-maven-3.9.9/bin/mvn.cmd -o -f backend/pom.xml '-Dtest=ArkAssetPoolTest,VirtualAvatarServiceTest,ArkAssetClientTest,SeedanceAvatarRecoveryServiceTest,FreeCreationAvatarRecoveryServiceTest' '-Dark.avatar.worker-enabled=false' test
```

| 测试类 | 数量 | 结果 |
|---|---:|---|
| ArkAssetClientTest | 7 | 通过 |
| ArkAssetPoolTest | 19 | 通过 |
| VirtualAvatarServiceTest | 10 | 通过 |
| FreeCreationAvatarRecoveryServiceTest | 12 | 通过 |
| SeedanceAvatarRecoveryServiceTest | 7 | 通过 |
| 合计 | 55 | 0失败、0错误、0跳过，BUILD SUCCESS |

Maven于22:37:59结束，耗时约2分18秒。初次沙箱执行无法访问所需Maven缓存，授权后的离线重试成功。出现既有编译告警、commons-logging提示及H2/Flyway版本兼容提示，不将其表述为无告警全量构建。

## 没有执行

- 没有新增或修改业务测试以复现审计中的新路径风险。
- 没有执行完整后端测试、前端测试或浏览器交互验收。
- 没有执行真实MySQL并发/故障注入。
- 没有核对生产部署版本、实时库存、重复资产数量、账号实际配额/费率、当前开关或供应商完整项目列表。
- 没有调用线上注册、删除、COS清理或付费生成。

## 证据限度

现有测试通过证明当前已覆盖的保护行为在该离线环境中通过，不能证明新增规划已经实现。尤其M03未知态回写、M09新建run远端注册、M10归档准入与清理竞争仍属于待新增回归和现场核验的领域。

两个审计子代理均在工具工作开始前因服务协议不支持加密agent消息而失败；本轮所有审计由主会话完成，不引用不存在的独立复核结论。

## 2026-12-02补充验证

本次针对桶复制和二次复审追加源码检查，保留上面的2026-12-01结果作为历史记录，不把55项算成本轮重新运行。

实际运行（JDK17，离线Maven）：

```powershell
$env:JAVA_HOME='C:/Program Files/Java/jdk-17'
& ./.temp/tools/apache-maven-3.9.9/bin/mvn.cmd -o -f backend/pom.xml '-Dtest=AsyncImageSourceTest,AsyncImageCopyServiceTest,AsyncImageStorageTest,ObjectStorageServiceCosTest,MediaUploadSessionServiceTest,CloudInfiniteProcessingServiceTest,FailedDisplayOutputCleanupServiceTest,VideoTailClipStorageTest' '-Dark.avatar.worker-enabled=false' test
```

| 实际执行类 | 用例数 | 结果 |
|---|---:|---|
| AsyncImageSourceTest | 3 | 通过 |
| AsyncImageCopyServiceTest | 3 | 通过 |
| AsyncImageStorageTest | 1 | 通过 |
| ObjectStorageServiceCosTest | 29 | 通过 |
| MediaUploadSessionServiceTest | 9 | 通过 |
| CloudInfiniteProcessingServiceTest | 23 | 通过 |
| VideoTailClipStorageTest | 2 | 通过 |
| 第一组实际合计 | 70 | 0失败、0错误、0跳过 |

第一组于00:11:21 +08:00结束，BUILD SUCCESS，约52秒。初次沙箱访问缓存失败，批准后的离线重试成功；没有为此下载依赖。实际七个Surefire XML报告的计数和更新时间已独立核对。命令中FailedDisplayOutputCleanupServiceTest未匹配真实类，因此不计入执行覆盖；已另选实际的FailedDisplayOutputCleanupPersistenceTest补跑。

```powershell
& ./.temp/tools/apache-maven-3.9.9/bin/mvn.cmd -o -f backend/pom.xml '-Dtest=FailedDisplayOutputCleanupPersistenceTest' '-Dark.avatar.worker-enabled=false' test
```

补跑于00:15:47 +08:00结束，约61秒，54项、0失败/错误/跳过，BUILD SUCCESS；XML报告已核对。使用H2及mock COS/存储，包含既有派生清理关联/并发保护测试，不是实际COS删除或MySQL验收。两次合计8个实际测试类、124项通过。保留既有编译告警、commons-logging及H2/Flyway版本提示，不称为无告警全量构建。

文档验证：六个R阶段、54个唯一且连续的A编号、C01-C05五条链路与G01-G07七项缺口；新增复审51处完整/简写源码及历史文档行号存在，Markdown相对链接有效；原生六阶段格式有效。存在性检查之外，人工核对了复制源HEAD、目标登记顺序、归档收尾、Pool迟到写入及配置路由。

新A40-A54未编写故障注入测试；本次既有mock/H2验证不代表它们通过。未做真实COS跨桶权限/生命周期/整桶Replication配置检查、MySQL竞争、浏览器或线上验收。未进行业务代码编辑、部署或真实资源操作。

## 2026-12-02多轮规划整合验证

本次仅修订主规划、索引、验收矩阵及工作记录；原M01-M12审计和C01-C05/G01-G07复审保留为历史依据，没有重跑上文55项或124项测试。

实际完成的文档检查：

- PowerShell结构断言通过：A01-A64共64个唯一且连续的验收编号；R0-R5共6阶段；12模块影响应对行、5条复制链路完整；7个复审缺口标识及全部跨文档A/M/C/G/R引用均可解析。
- 11个本地Markdown链接存在，代码围栏配对，没有合并冲突标记。
- 原生规划格式校验通过：7 phases。Phase 7记录本次整合，不把R0-R5未来实施复选项标为完成。
- 人工一致性复核：按需入库不等于所有URL强制注册；占用释放不等于立即删除；素材共享不合并视频任务、取消或计费；复制失败不重新付费生图；归档门禁保留已受理结果收尾；跨项目/自由创作归属不被混同。
- 核对多轮要求均有主规划落点：当前/目标对照、逐模块业务影响、C01-C05复制兼容、G01-G07开发门槛、多人独立consumer、R0-R5顺序、灰度及回滚。具体字段/API/锁顺序仍是R0实施契约交付，不宣称本路线图已等同开发规格。

A55-A64是新增规划要求，没有编写或执行相应业务测试。本次没有重新核验部署代码、线上桶配置、实际账号配额、真实同assetId多人并发，也没有业务代码修改、部署、付费调用或资源删除。
