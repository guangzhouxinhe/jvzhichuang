# 视频模型入口调整发布记录

- 代码提交：`bb0e4e8`，4 个前端文件修改，无新增/删除业务文件；后端逻辑不变。
- 布局：顶部显示当前模型；各分镜生成操作旁显示模型选择器，沿用整个页面共享的模型状态。
- 验证：161 项分镜测试通过；lint/tsc、antd lint 通过（既有警告）；生产构建成功。
- 发布目录：`/opt/antv/releases/20261126-bb0e4e8-frontend/dist`。
- 发布包 SHA256：`3dad16fb3b362b42e983531bb990f282e6b4c34d329fdbd46f0755716c2f8db7`，上传后校验一致。
- 仅原子替换 `/opt/antv/current/frontend` 链接；current release 保持 `20261125-8ff57af`，后端 JAR 校验一致，未重启后端。
- 域名首页返回新版 `umi.bfd366b2.js`；分镜资源 `p__projects__production-workbench__storyboard.34d041d7.async.js` HTTP 200；IP 首页 HTTP 200；antv/nginx active。
- 未进行线上登录后的浏览器视觉验收，等待用户验收。

## 回滚

旧前端文件保留。备份记录：`/opt/antv/backups/frontend-bb0e4e8/`。

执行 `bash /opt/antv/backups/frontend-bb0e4e8/rollback.sh` 可切回旧前端链接，不动后端和数据库。脚本已通过 `bash -n`，并检查当前发布路径以防覆盖后续发布。代码回滚使用 `git revert bb0e4e8`。
