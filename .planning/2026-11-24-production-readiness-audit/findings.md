# Findings & Decisions

## Requirements
-

## Research Findings
-

## Technical Decisions
| Decision | Rationale |
|----------|-----------|

## Issues Encountered
| Issue | Resolution |
|-------|------------|

## Resources
-

线上 ee9fa8a，服务正常。商品仅 TENANT_TRIAL/TRIAL/INTERNAL，无会员套餐和积分包；权益0；人工发放0。模型成本/积分价格版本均0；视频模型4个均禁用且为占位 endpoint。已存在认证器行但绑定状态待核对。

最终证据与建议见 docs/production-readiness-audit-20261124.md。已绑定认证器1；AI任务/积分流水/媒体处理任务0；内部模式true、支付false、HTTP与非Secure Cookie；监控默认关闭。

用户授权执行商品补齐。历史正式方案：创作月卡49.9元/月6000积分；积分包1000/5000/10000对应9.9/49.9/99元。复用配置，不复用历史毛利假设。

空目录已解决，报告P0商品缺口由 package-catalog-release-20261124.md 更新；模型计价缺口仍在。
