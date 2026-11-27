# 2026-11-25 域名与 HTTPS 接入

- 正式访问入口：https://aigc.h-xz.cn ，DNS A 记录指向 106.52.2.124。
- 新增站点配置：`/etc/nginx/conf.d/antv-domain.conf`。复用原 IP 站点的前端目录、API、materials 与腾讯 CI 回调代理规则，保留回调访问日志关闭设置。
- 域名 HTTP 返回 301，跳转到同路径 HTTPS；TLS 启用 1.2、1.3。
- 证书目录：`/etc/nginx/ssl/aigc.h-xz.cn/`，目录 700，证书及私钥 600。证书与私钥匹配，域名 SAN 正确。
- 证书到期时间：2027-02-23 13:59:59（北京时间）。本次没有配置自动续签。
- `/opt/antv/shared/env` 更新 `APP_PUBLIC_BASE_URL` 为新 HTTPS 域名、`OBJECT_STORAGE_CI_CALLBACK_URL` 为新域名下原回调路径、`AUTH_SESSION_COOKIE_SECURE=true`。配置仍为 root:antv 640。
- 已重启 antv 并 reload Nginx。原 IP 和其他域名的站点配置未改动；启用 Secure 会话 Cookie 后，应使用 HTTPS 新域名登录。

## 验证

- `nginx -t` 通过；antv、nginx 均为 active。
- 公网 HTTPS 证书校验通过，首页 HTTP 200；HTTP 域名返回 301 到 HTTPS。
- `/api/public/capabilities` 返回 success=true；注册、支付、微信仍关闭。
- 新域名 Origin 获得匹配的 Access-Control-Allow-Origin 与凭据允许响应头。
- 浏览器访问域名后跳转到 `/user/login?redirect=%2F`。
- 未使用业务账号进行登录、上传、生成、媒体播放和真实 CI 回调验收；未验证实际登录响应的 Secure Cookie 属性。

## 回退

服务器备份目录：`/opt/antv/backups/domain-20261125-165148`，包含原 env 与 antv-ip.conf。目录权限 700。

如需回退，移出新增的 antv-domain.conf，恢复备份 env 并确认 root:antv 640，执行 `nginx -t` 成功后 reload Nginx，再重启 antv。证书保留在服务器受限目录；凭据与私钥不纳入仓库。
