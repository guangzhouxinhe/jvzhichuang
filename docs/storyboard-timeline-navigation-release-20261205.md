# 2026-12-05 分镜时间导轨前端发布记录

## 发布结果

- 目标：`106.52.2.124`（公网入口 `https://aigc.h-xz.cn`）。
- 发布类型：仅前端静态资源；未重启后端、未执行数据库迁移。
- 新发布目录：`/opt/antv/releases/202612051755-timeline-navigation`。
- 上一发布目录：`/opt/antv/releases/202612041345-d6d30789`，已保留用于回滚。
- 回滚备份：`/opt/antv/backups/202612051755-timeline-navigation`，包含上一版本路径和 `dist-before`。
- 发布后 `/opt/antv/current` 指向新发布目录，`antv.service` 保持 `active`。

## 制品校验

- 本地前端归档：`.temp/202612051755-timeline-navigation-frontend.tar.gz`。
- 上传归档 SHA-256：`cd18a55531189a50f76a863590d824ea624c77a0ed2f544a306db5e65cf16888`。
- 线上 `/opt/antv/current/frontend/dist/index.html` SHA-256：`3cb35bbe050b9279643ed270496cf0ea7c324ac7fa03bf67de9b364704b990f7`。
- 公网首页响应与本地 `frontend/dist/index.html` 内容 SHA-256 一致：`3cb35bbe050b9279643ed270496cf0ea7c324ac7fa03bf67de9b364704b990f7`。
- 公网视频路由 chunk 返回 HTTP 200，包含 `video-timeline` 导轨实现；主 bundle 返回的视频路由映射为 `p__projects__production-workbench__video.c23c202b.async.js`，样式为 `p__projects__production-workbench__video.d9dd7a7f.chunk.css`。

## 线上验收

- `https://aigc.h-xz.cn/`：HTTP 200，页面标题为“剧智创”。
- `https://aigc.h-xz.cn/api/public/capabilities`：HTTP 200，注册、在线支付、微信能力均保持关闭。
- `https://aigc.h-xz.cn/projects/44/production-workbench/video`：未认证时按预期跳转 `/user/login`；没有使用业务账号代登录，也没有触发生成、合成、选定、下载或其他业务写请求。
- 浏览器线上完整导轨交互仍需要具备有效业务登录态后由用户验收；本次已证明静态资源发布和未认证入口健康，未把未登录结果冒充为业务功能验收。

## 回滚

前端-only 回滚可将 `/opt/antv/current` 原子切回 `/opt/antv/releases/202612041345-d6d30789`，并保留当前新目录供排查；本次没有修改后端 JAR、数据库或共享配置。
