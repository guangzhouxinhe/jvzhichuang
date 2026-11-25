# 异步生图实施进度

用户已授权继续实施。当前只完成独立协议基础代码，尚未接入业务或部署，不代表线上生图问题已修复。

新增：
- AsyncImageProtocol：请求构造、受理响应及任务状态校验。
- AsyncImageHttpClient：30 秒短请求提交/查询，禁用重定向，不自动重提，轮询暂时失败返回退避信息。
- AsyncImageSource：按配置桶、地域、前缀、任务号和序号严格校验产物 URL。
- 三个对应测试文件。未修改原业务文件。

下一步：持久化提交前状态/任务号/凭据路由快照/期限/产物；接入工作台及自由创作调度；源 HEAD、条件 CopyObject 和目标校验；原图登记与万象处理恢复；终态与账务测试；真实线上验收。客户端返回的图片 URL 仍须先过 AsyncImageSource 才能用于复制。

线上只读核对：供应商地址 http://89.58.47.162:8080，模型 gpt-image-2，模型配置只有 responsesModel/quality/outputFormat；env 只有业务桶 jvzhichuang-1300885142、ap-guangzhou，没有异步源桶配置。文档给的是示例桶，不能用作实际授权范围。

需供应方提供真实 source-bucket、region、source-prefix，并说明 CVM 角色如何取得源对象读取权限。不得从未知图片 URL 自动信任源桶。没有发起收费生成探测。

## 后续实际探测（用户继续授权后）

- 使用线上加密供应商配置，在服务器内存解密后提交一次 gpt-image-2、low、1024x1024 的测试图，没有输出密钥，没有绑定业务资产。
- HTTP 202，任务 imgtask_3be18c66bc334eeab49588adf7da2168；随后查询 HTTP 200 completed。
- 实际源桶 sub2api-images-1418200553，地域 ap-guangzhou，前缀 images/。这属于中转侧的存储；项目自身仍只有 jvzhichuang-1300885142。
- 源对象 images/imgtask_3be18c66bc334eeab49588adf7da2168-0.png：当前 CVM 角色 HEAD 返回 403，无签名 HEAD 同样 403。不能上线后假定复制可用。
- 服务端回执 /opt/antv/backups/async-probe-20261125/，提交标记防止重复测试生成。
- 新增 AsyncImageCopyService 及测试：支持同桶或同地域跨桶，限定可信来源和独立原图目标，源 HEAD 限长/MIME/ETag，ETag 条件复制、禁止覆盖、目标内容摘要及 STANDARD 缺省校验。
- 后续需中转方开放源前缀读取给项目角色（同时核对角色侧授权），或调整中转上传到业务桶的独立前缀。不要开放整个业务桶公有读写。
- 尚未接入持久化/执行器/账务与自由创作，未部署异步版本；不得宣称线上已改为异步。

## 单对象跨账号授权复验

用户告知源方授权账号 100012395845，对象 images/imgtask_3be18c66bc334eeab49588adf7da2168-0.png，操作 GetObject、HeadObject。

服务器重新获取实例元数据凭据，角色名称确认 XinheAssetsCVMRole。SDK 签名 HEAD 仍返回 HTTP 403；追加 Range bytes=0-0 的签名 GetObject 返回 403 AccessDenied / Access Denied。请求标识 NmIwNjlmYjBfOTJkMjBjMWVfNjkyMF84Yzk3NTBm。

HEAD 未通过，未发起 CopyObject，未写目标验收对象。需核查源侧 principal 是否匹配实际角色所属账号/角色身份，以及角色侧是否有对源桶该精确对象的读取授权；现有事实不足以判定哪一侧策略有误。单对象授权即使通过也只用于本次验收，不覆盖后续任务。

## 再次授权复验：通过

用户要求重试后，重新获取 XinheAssetsCVMRole 临时凭据。对同一测试对象签名 HEAD 成功；携带源 ETag 条件和 forbid-overwrite 的 CopyObject 成功。

- 目标：jvzhichuang-1300885142/maintenance/async-copy-check-20261125/imgtask_3be18c66bc334eeab49588adf7da2168-0.png。
- 源/目标大小 1748394 字节、image/png、ETag 21c3a0b468c54a9b9d12aba266bcaed0、CRC64 4460966416888340555 一致；目标 STANDARD。
- 目标下载解码成功，实际尺寸 1536×1024（提交参数曾为 1024×1024，以真实产物为准）。SHA256 e681229b7340b847d4af00bf075979e96e2e7f75119fad29c3b98ba24e1e6dd1a。
- 服务器回执 /opt/antv/backups/async-probe-20261125/copy-verified.json。
- 未再次生成、未改业务资产/积分，仅创建独立验收对象。当前证明仅限该单对象授权；后续动态任务仍需源前缀权限。

## 新对象前缀授权复验（2026-11-25）

两次独立新生成均已完成，分别签名 HEAD、COS 服务端跨桶复制、目标元数据比对及下载解码成功，无重复提交。
- imgtask_49647e21381e48029e84a05aa8f6f3d5：1650573 字节，1536×1024，SHA256 01f837946fb884998fa892ab47721af18102635496026bf07c3aa9b7d37c81be。
- imgtask_2acaaaa7febf42cfa63a59cdb2248e95：1651113 字节，1536×1024，SHA256 0c673caf9cd74b7f3571e65ea545a32e918db12e5a6f703bc4f5181a46e3f052。
- 目标均位于业务桶 maintenance/async-prefix-check-20261125/；服务器证据 /opt/antv/backups/async-prefix-check-20261125/{0,1}.verified.json。
- 证明授权已覆盖原单张测试对象之外的新产物；业务异步接线仍在实施，未发布。
- 新增 V179 与 AsyncImageTaskStore：执行 ID 唯一提交守卫、加密凭据和路由快照、任务号/期限/下一次查询/结果保存。存储层重启与禁止重复受理测试通过；协议/HTTP/源校验/复制测试合计 13 项通过。尚未接入业务，不改变线上行为。
- 子代理通道返回 unsupported_encrypted_agent_content，均在执行前失败，由主代理继续。

## 业务接线与本地验证

新增 AsyncImageTaskStore/V179、AsyncImageCoordinator、AsyncImageStorage，接入工作台、自由创作及并发配额。保留原同步路径供未启用的服务商使用；新提交仅限显式配置 provider-id，已有异步记录即使关闭开关仍继续查询。
- 请求前持久化守卫、加密凭据/路由/源桶快照；受理后保存任务号与期限；暂时查询失败退避。查询不重复调用模型。
- 固定原计费 attempt/log；部分存储失败保留结果 ID 和目标 key，原图走 COS CopyObject 后继续 CI。
- 默认禁用；部署需显式配置 enabled、provider-id、source-bucket、source-region、source-prefix。
- 串行 Maven package 成功，55 项相关测试通过（包含真实 H2 迁移、重建协调器恢复、一条调用日志、并发占用、存储重试）；frontend lint 0错误/14警告/4提示，antd 0错误/9既有用法警告。
- 构建 SHA256 c097ee5db637aa7186bf02c38f08ae29eb13877f6f41ba901592ffec2d627549。
- 部署验收尚未完成。并行 Maven 输出目录冲突已通过串行 package 重建排除。

## 上线状态
见 docs/async-image-deployment-20261125.md：8ff57af 已发布；自由创作成功且原图/缩略图HTTP200。工作台 result25 原图READY、task11 RENDERING，阻塞为腾讯 CI 未开启独立 imageSlim 极智压缩开关。两任务上游均完成且各只有一次调用，不能重生成。整体目标尚未完成。
