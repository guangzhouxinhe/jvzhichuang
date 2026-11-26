# Gemini 原生生图发布及阻塞记录

- 实施提交 `fc1abca`：新增协议类、6 项原生协议测试及计划；修改 GeminiAdapter 和服务商连接测试。隔离构建基于已提交源码，未包含其他未提交变更。
- Maven package 成功：6 项原生协议测试、10 项服务商测试通过。测试先复现旧 `/images/generations` 路径错误，再通过原生接口测试。
- 发布目录 `/opt/antv/releases/20261126-fc1abca`；JAR SHA256 `c662185f08d0123f89dd52408d4cc993bda7332bfe67b084d9a9db01daf50563`，上传校验通过。前端沿用发布时 current/frontend 的实际路径。
- 线上模型列表使用后台现有密钥返回 `models/gemini-image`、`models/gemini-4-hydrogen`。模型15真实编码由 `gemini-nano-banana-2.1` 修正为 `gemini-image`；其他模型未改。
- `/api/platform/ai/providers/2/test` SUCCESS：仅验证连接/鉴权/模型可见性，未生成图片。
- 模型15缺少计费配置，首次提交在生成前被拒绝。通过业务价格发布接口沿用模型7当前内测价格：IMAGE 成本0.6 CNY/126积分，INPUT_IMAGE成本0.02 CNY/4.2积分，CALL为0；成本与积分版本ID均12。这是内部临时配置，不声称为 Gemini 官方价格。
- 自由创作验收任务3、执行172、调用日志800：上游HTTP400，失败，无输出。一次额外最小原生请求确认上游具体错误：`gemini-image is unavailable without a Google account cookie ... Add a cookie in the admin panel (Cookie pool) or via --cookie-file`。
- 实际阻塞位于信计网关 Google 账号 Cookie 池，需其管理方补齐。未继续反复调用。尚未通过真实出图、COS入库和结算全链路验收。
- 执行172：`SETTLEMENT_REVIEW_REQUIRED`，预占126积分、结算0、释放0；待核查上游后通过规范结算途径处理，未直接修改余额。

## 回滚与继续

备份 `/opt/antv/backups/gemini-native-20261126/` 包含原release、前端、model15.sql、价格发布回执。`rollback.sh` 通过bash语法检查，可在无运行任务且仍为本发布时切回旧release并恢复旧模型编码；保留价格历史和账本，不删除已产生记录。

待网关修复Cookie池后再做一张真实平台生图验收，明确检查预占释放/结算、展示图和原图访问。参考图真实生成、多图/2K/4K尚未验收。当前参考图HTTP下载不跟随重定向，沿用文档限制。
