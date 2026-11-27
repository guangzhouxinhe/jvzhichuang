# 火山视频官方价格发布（2026-11-25）

用户授权全部火山模型按当前官方报价配置，确认 Flash 实为 Seedance 2.5 flash，积分按 210/人民币成本。

来源：https://docs.volcengine.com/docs/ark/model-pricing?lang=zh ，页面更新时间 2026-11-24 15:16:01。参数来源：https://ark.volcengine.com/region:cn-beijing/docs/seedance-2-5 。

服务器 106.52.2.124，发布生效时间北京时间 2026-11-25 19:37:32。模型 ID 1、2、3、4、14 的成本/积分版本分别为 7、8、9、10、11，均 PUBLISHED。成本及积分各 28 条 OUTPUT_TOKEN 计价条件，单位百万 Token；按 resolution 和 referenceVideo 匹配，无任意缺省费率。完整数字见同目录 video-official-pricing-20261125.json。

通过维护工具调用现有 AiModelPriceService、AiModelPointPriceService 发布，保留历史；未修改文本、图片价格、商业套餐或既有积分余额。复用 scripts/billing 发布工具，维护副本移除与本任务无关的商业套餐校验，补充当前依赖 WorkbenchPointPolicy；仅验证明确存在的条件，不增加无条件默认价。check/apply/verify 退出码均 0，resolver 和积分计算验证全部条件通过。发布前 AI 活动任务为 0，停止服务期间完成事务发布，服务恢复 active，HTTPS 能力接口 200。

Flash 模型 ID 14 内部编码 SEEDANCE_2_0_FLASH 保留，显示名称改 Seedance 2.5 Flash；从当前 2.5 配置派生，限制 480p/720p、4–30 秒、10 图片/5 视频/5 音频，原配置为空；其余素材校验保留现有实现。未宣称完整验证 Flash 或 2.5 特有编辑/首尾帧流程。未创建付费任务或浏览器实际重试预估。

服务器备份和回执：/opt/antv/maintenance-video-test-20261125/ 下 before-video-pricing.sql、receipt.json、receipt.json.before.json、flash-config-before.json、price-check.log、price-apply.log、price-verify.log。价格已生效；回退前检查新版本是否已被任务引用，不可删除计费历史。
