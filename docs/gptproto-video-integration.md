# GPTProto 文生视频

`GPTPROTO` 是独立供应商，包含 Seedance 2.0 Fast、Seedance 2.0 Mini、HappyWan Prime 和 Seedance 2.5。后端读取 `GPTPROTO_API_KEY`，使用平台现有的视频任务调度、积分预留、轮询和结果转存。四个模型共用凭证和结果查询端点，每个模型使用各自的提交端点。

自由创作通过模型配置显示可选时长和分辨率。首版只支持纯文生视频，不接受首尾帧、图／视频／音频参考，或方舟 `asset://` 素材。Fast 支持 4 至 15 秒；Mini 和 HappyWan Prime 初次接入限制为已验证的 5 秒。HappyWan Prime 默认使用 1080p。GPTProto Seedance 2.5（`dreamina-seedance-2-5-260628`）支持 4 至 30 秒、480p／720p／1080p 和固定画面比例。

`V238__gptproto_video_models.sql` 和 `V239__gptproto_seedance_25.sql` 注册四个模型。`V240__gptproto_video_pricing.sql` 复制 MAGI 2 当前有效的通用按秒积分价和内部成本配置，为四个模型发布各自的价格版本，再启用模型。线上核对时积分价为 105 积分/秒、0 积分/次；复制的成本是平台暂用记账配置。若找不到任一有效按秒模板，模型保持停用。不修改既有模型价格或默认模型。凭证由服务端环境变量配置。

2026-12-16 的生产出口测试对每个模型提交了一次 5 秒生成，四个任务均返回 `succeeded` 和 MP4。测试只访问 GPTProto，未创建平台订单或积分扣款。
