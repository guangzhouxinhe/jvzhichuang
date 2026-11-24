# 风格展示图恢复记录（2026-11-24）

本记录更新 `handoff-20261124.md` 中的风格图片阻塞状态：用户确认策略已关联到 `XinheAssetsCVMRole` 后，实际 COS 请求成功，展示图恢复完成。历史交接记录保留原时点状态，以本记录为准。

## 结果与验证

- 桶：`jvzhichuang-1300885142`，区域 `ap-guangzhou`；使用 CVM 角色临时凭据。
- 旧版 139 张、2.0 版 11 张，共 150 张展示图恢复至现有应用读取的对象键。
- 全量验证：稳定图片 API → COS 签名跳转 → HTTP 200 → 完整图片解码 → SHA256 与恢复缓存一致，150/150 通过。
- 从服务器通过公网 IP 的 Nginx 入口分别抽查 V1、V2 各一张：HTTP 200、图片解码、摘要匹配通过。此项不代替外部客户端浏览器验收。
- 恢复前数据库备份 `/opt/antv/backups/before-style-restore-20261124.sql.gz`，`gzip -t` 通过；尚未做数据库恢复演练。

## 实际变更

- COS：补入 150 张旧站公开展示图，存在对象先核对内容，相同则复用，不覆盖不同内容。
- 数据库：为 11 张 V2 展示图新增 `media_object` 记录，`tenant_id=0`、`asset_type=STYLE_LIBRARY_V2`、`rendition_type=DISPLAY_IMAGE_SLIM`、`status=READY`；V1 沿用 `style_library.storage_path`。
- V2 对象键使用现有清单身份与展示路径；版本标识沿用原图清单摘要，展示内容 checksum 记录真实展示文件摘要，两者不可混同。
- 未修改业务源代码、数据库结构、前后端发布产物或应用环境配置；未修改 CLAUDE.md、code_of_conduct.md。
- 维护脚本及回执位于 `/opt/antv/maintenance-style-20261124`：`restore-displays.py`、`verify-displays.py`、`samples/restore-receipt.json`、`samples/verification.json`、`verify-final.log`。
- 维护中解决了 SQL 字符集排序规则不一致，并将新增 V2 记录的展示类型修正为读取器要求的 `DISPLAY_IMAGE_SLIM`，最终重新执行全量验证通过。

## 边界与回退

恢复素材来自旧站 `https://antv.aixmax.cn` 的公开展示接口，是处理后的展示图，不是原始 PNG。未创建 ORIGINAL 媒体记录或万象处理任务，不能据此认定原图压缩、回调、用户上传、视频 Range 或完整生成业务链路已验收。

本次无需代码回滚。若需撤销数据恢复，先依据恢复回执核对对象摘要及新增记录身份，只处理此次新增且未被后续业务修改的数据；不要直接全库覆盖或批量清空桶。数据库备份仅作为核对与必要时恢复的依据。浏览器风格选择界面的最终人工体验仍待用户确认。

Git 文件范围：A `docs/style-preview-restoration-20261124.md`；M 无；D 无。此前未提交的规划与交接文件不属于本次提交。
