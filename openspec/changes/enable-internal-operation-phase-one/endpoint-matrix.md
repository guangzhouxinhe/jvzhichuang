# 内部模式 HTTP 启停清单

代码前盘点：2026-11-23，基于 7d97c44。内部模式禁止外部交易与微信操作；默认外部模式原行为不变。

| HTTP/路径 | 安全链 | 内部模式 | 外部副作用/保留原因 | 验证目标 |
|---|---|---|---|---|
| POST /api/tenants/{tenantId}/commercial/orders | 主链，session/CSRF/权限 | 拒绝 | 创建订单、微信支付 | 服务零调用 |
| POST /api/tenants/{tenantId}/commercial/orders/{orderId}/refresh | 主链 | 拒绝 | 查询微信交易、结算 | 服务零调用 |
| POST /api/platform/commercial/orders/{orderId}/reconcile | 主链，平台权限 | 拒绝 | 微信对账、补发 | 服务零调用 |
| POST /api/commercial/payments/wechat/notify | 主链，匿名且免CSRF | 拒绝 | 通知推进支付状态 | 匿名也拒绝，服务零调用 |
| GET/POST /api/wechat/component/callback、events、messages/{appid}（各实际映射方法） | 主链，匿名回调 | 拒绝 | OAuth/ticket/消息处理 | 服务零调用 |
| GET/POST/PATCH/PUT/DELETE /api/team-miniapps/**（各实际映射方法） | 主链，session | 拒绝 | 授权、绑定、代码上传、发布/下架、预检查、小程序查询 | 直达及已认证请求拒绝 |
| GET/POST/PUT/DELETE /api/miniapp/**（各实际映射方法） | Order(1)独立Bearer链，控制器校验身份 | 拒绝 | 小程序登录/播放/观看状态 | 无后台Cookie亦拒绝 |
| GET 租户与平台 commercial/orders 路径 | 主链及原租户/平台权限 | 保留 | 只读历史/待处理订单；response仅查本地payment.codeUrl | 原授权仍生效 |
| GET commercial/subscription/{current,queued,grants} | 主链 | 保留 | 订阅/赠送历史 | 回归 |
| /api/platform/tenants/grant-options、{id}/package-grants；admin-authenticator | 主链及原管理员/认证器 | 保留 | 原幂等额度发放 | 回归权限、幂等、账本 |
| platform/commercial/packages、entitlements | 主链及原平台权限 | 保留 | 套餐配置是管理员赠送基础 | 不按commercial前缀整包禁用 |
| /api/drama-library/** | 主链及原权限 | 保留 | 本地剧库CRUD/预览 | 不随微信入口一起隐藏 |

实现边界：MVC HandlerInterceptor 在控制器前拒绝，两条安全链都进入 DispatcherServlet；被安全链先拒绝的请求也不会进入业务。按控制器类型识别被停用业务，保留查询方法；不依赖不完整的前端隐藏。

调度：CommercialPaymentLifecycleScheduler 已按 commercial.wechat.enabled=true 装配，内部模式强制该配置不能为true；保留订阅发放、任务结算调度。drama 包未发现 @Scheduled。后续还需验证调用方与前端直达路由。

旧环境切换：先在仍可处理回调的外部模式停止接收新付款并完成在途交易核对，然后再切内部模式关闭通知/查询调度。此批不声称自动执行旧交易迁移；GET可能包含历史二维码，旧环境必须先完成在途收尾，不可直接切换。

补充：POST /api/platform/tenants/{tenantId}/trial-package 在内部模式拒绝（主链）。该旧路径直接调用 TenantTrialService.assign，虽有平台权限但不经过管理员认证器；内部额度必须走 package-grants。前端保留管理员赠送并隐藏旧试用按钮；外部模式不变。开户和加入团队未发现自动调用试用发放。
