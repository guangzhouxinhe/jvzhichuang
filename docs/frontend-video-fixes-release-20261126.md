# 前端视频工作台修复发布（2026-11-26）

- 用户授权上线；仅发布前端，后端、数据库与选用记录未修改，未触发生成或扣费。
- 包含固定145px居中分镜卡片、有效历史视频预览与封面、积分余额和预估同步刷新、缺图弹窗刷新提示。
- 新前端：`/opt/antv/releases/20261126-video-ui-fixes/frontend`。原子切换当前release的frontend软链接，后端未重启。
- 上一前端：`/opt/antv/releases/20261126-bb0e4e8-frontend`，保留。新目录保留旧哈希静态资源以兼容已打开页面。
- 备份：`/opt/antv/backups/frontend-video-ui-20261126/frontend-before.tar.gz`，gzip校验通过；previous-frontend.txt保存原指针。
- 包SHA256：`d5cd9818817eff079108268105e9b35df9b53e9eb1e2650629a7f5ffdbfdb547`，上传前后一致。
- 公网首页SHA256：`e05b33bd93f04915e1e4522a29f6a78aa7d1b39ed4e3458e116e34f6da18fc9d`，与本地一致。
- 视频JS SHA256：`6c095fbe817bdee946ceaad3e136f2e528456e7f223515729567c629d17d475c`；CSS：`84ce4b3189e7a6e989368479644adfd7394901565237578d5af7f5f407c93503`，公网与本地一致。
- 本地验证：积分相关80项测试、视频工作台22项测试通过；lint/TypeScript、antd检查、生产构建通过，保留既有警告。
- 线上首页、项目2视频页、公共能力接口HTTP200；antv/nginx active。未进行登录后浏览器视觉验收或付费任务测试。
- 回退：将`/opt/antv/current/frontend`软链接原子切回上述上一前端，无需回退数据库或重启后端。
- 发布源码基线345e7bd，包含本会话尚未提交的前端改动；未打包其他未提交后端修改。
