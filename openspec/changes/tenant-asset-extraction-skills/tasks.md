# 团队资产解析 Skill 实施任务

用户已确认目标并授权实施、测试及上线。优先新文件，现有文件仅做必要接入。排除 COS 修复和此前暂停事项。

- [x] 确认独立范围并启动目标模式。
- [x] 定位现有团队管理、运行覆盖、项目选择及任务指纹入口。
- [x] 明确并记录最小实现设计、权限边界、预期 A/M/D。
- [x] 新增资产解析团队覆盖策略并接入现有 CRUD、运行选择与修订指纹；保持系统契约不可被团队元数据放宽。
- [x] 扩展团队 Skill 页面模板选择，保留现有分镜路径。
- [x] 验证 OWNER/ADMIN、成员只读、非成员/跨团队拒绝、冲突与恢复默认。
- [x] 验证选中方案才加载团队层、快照隔离、团队修订使任务指纹变化、旧分镜行为不变。
- [x] 完成前端相关测试、lint/tsc、antd 检查及生产构建。
- [x] 按 A/M/D、目的、验证与回退记录提交 Git；不混入此前未提交的交接文档。
- [x] 备份并上线，验证新入口与权限、服务健康，记录结果。

## 当前发现

- OpenSpec CLI 当前不可用，手工维护变更文档，不宣称 CLI 校验通过。
- 可复用 tenant_workflow_skill 表、修订锁与现有模板/保存/恢复 API，无需重复建表。
- TenantWorkflowSkillService.requireEditable 目前只接受分镜两个 code；WorkflowSkillService.findTenantOverride 同样使用分镜白名单。
- 现有 requireManager 实际检查 MENU:AI_MANAGEMENT 权限，而不是直接 OWNER/ADMIN；控制器类级权限也可能影响普通成员只读。必须核对并满足此次已确认的角色要求，不能仅沿用名称假定权限正确。
- AssetExtractionSkillService 根据项目选择系统方案，fingerprint 当前只包含系统方案与基础规则修订；团队修改后必须参与指纹，避免重复任务复用旧结果。
- 前端入口 frontend/src/pages/ai-service-management/workflow-skills/index.tsx；不要修改生成服务目录。

## 继续位置

尚无业务代码修改。下一步检查 TenantWorkflowSkillRepository、WorkflowAgentRunner 的 Skill 快照组装、团队权限模型和前端新增模板交互，形成设计并实现。

## 实施进度（后端第一批，未测试未提交）
- 新增 TenantAssetExtractionSkillPolicy 及定向测试，限定资产解析 Agent 与系统声明的方案，并禁止团队变更 purpose/promptContract。
- WorkflowSkillService 接入资产解析覆盖判断；TenantWorkflowSkillService 接入方案检查与契约保护，并将写权限收紧为 OWNER/有效 ADMIN。
- 尚需核对 OWNER memberType、控制器普通成员读取权限、Repository Agent 归属、模板列表、新增选择 UI、指纹及集成测试。当前变更尚不能上线。

- 第二批：已接入团队修订指纹、团队资产解析列表归属、管理者模板选项接口；移除控制器菜单门禁，服务层保留成员读取/OWNER或有效ADMIN写入。尚需接口与前端回归证明权限。
- 定向 Maven 测试首次因沙箱依赖缓存访问失败，已提权重试，活动会话 1688，日志 .temp/tenant-asset-initial-tests.log。不要在该构建运行期间修改 Java 源文件。

- 第三批：策略测试 2 项已通过；原资产方案测试临时路径校验失败，改变测试 tmpdir 仍失败，现仅将该测试 fixture root 规范化为 toRealPath，不修改生产安全检查。
- 新增 TenantAssetExtractionFingerprintTest 覆盖修订变化、其他团队隔离、恢复默认。四组回归正在运行：会话 73871，.temp/tenant-asset-backend-tests.log。
- 前端已定位新增按钮固定 tenantSkillCode，下一步新增独立模板选择组件/服务文件并做最小接线；当前 TypeScript LSP 不可用，使用 Serena 范围读取。

- 第四批：新增独立 TenantSkillTemplatePicker.tsx 并接入原编辑器；动态模板、失败重试、切团队丢弃响应，Agent 筛选增加资产解析。未完成前端测试/格式检查/角色可见性接线。
- 后端 12 项回归中 3失败1错误：成员 GET 旧403预期应按新需求调整；平台列表400由旧分镜记录解析导致，已短路保留旧处理；非法code404已调整为白名单拒绝；模板测试仍存在 Windows 路径问题。下一步核对并修复测试，不可宣称通过。
- 指纹隔离与策略测试已通过；整个目标尚未提交或上线。

- 第五批：前端权限同步 OWNER/ADMIN 写、有效成员读，管理入口允许有效成员进入但不授予其他平台操作。tsc 已通过（入口最后一行接线后需随最终检查重跑）。
- 新增集成用例覆盖资产模板/保存/隔离/修订冲突/契约/恢复；旧成员只读预期已调整。后端重跑会话4503，日志 .temp/tenant-asset-backend-v2.log，仍运行时勿修改Java。

- 第六批：后端13项全部通过 (.temp/tenant-asset-backend-v2.log)。前端模板组件2项与原页面/access回归运行完成，日志 .temp/tenant-asset-ui-tests.log；新增独立 tenant-workflow-skill-access.test.ts 待下一轮运行。仍需运行快照集成覆盖、完整lint/构建/上线。

- 第七批：独立角色权限测试2项通过；前端lint/tsc通过，新增3个TS文件使用Biome格式化。执行器新增资产快照冻结/跨团队拒绝测试，WorkflowAgentRunnerTest运行中，会话12501，日志.temp/tenant-asset-runner.log。补充design.md。

- 第八批：WorkflowAgentRunnerTest 82项通过；antd检查通过（原有9提示）；前端与后端生产构建均成功（.temp/tenant-asset-frontend-build.log、tenant-asset-backend-build.log）。线上antv仍active、current仍20261124-d67a626。待提交并独立release上线，未切换。

- 第九批：ee9fa8a已发布到/opt/antv/releases/20261124-ee9fa8a，current已切换，antv启动正常。备份/opt/antv/backups/20261124-team-skills/database.sql.gz已gzip验证。上传前后SHA256一致：frontend bb1fce2ca8fa599563fd2ac898cbe4e98a37b0cab659dfdcb9bd445000547738；jar bff62324859ec2003c1237bfc787db81ea084b8a008db71b29083b3d72083b99。
- 线上登录、4模板列表、团队资产规则新增/读取/409冲突/Agent筛选/恢复默认全部通过；测试副本已清除，原团队记录为空且保持为空。待公网资源/浏览器可见性验收及最终文档提交，不能提前标记完成。


- 最终验收：Playwright公网登录成功，团队Skill页签显示模板选择与新增入口；打开资产解析框架编辑器，code及引用Agent正确，未保存草稿。线上真实API已验证完整创建/读取/409/筛选/恢复链路。目标功能验证完成；不宣称执行真实付费资产生成。
