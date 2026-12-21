# GPTProto 视频生成

`GPTPROTO` 是独立供应商，包含 Seedance 2.0 Fast、Seedance 2.0 Mini、HappyWan Prime 和 Seedance 2.5。后端读取 `GPTPROTO_API_KEY`，使用平台现有的视频任务调度、积分预留、轮询和结果转存。四个模型共用凭证和结果查询端点，每个模型使用各自的提交端点。

分镜与自由创作共用参考素材校验和音频适配。V241 复用已有 Seedance Fast 素材约束，按模型设置参考数量，并给每款模型配置并发 10。V244.5 和 V244.6 单独将 GPTProto Seedance 2.5 的参考素材上限调为 30 张图片、10 段视频、10 条音频。视频和音频单段 2 至 30 秒，分别累计不超过 30 秒。提交时将 COS 链接按图片、视频、音频各自的引用顺序发送，不向 GPTProto 发送方舟 `asset://` 标识。无素材走文生、单图走图生，混合素材走参考生成。

`V238__gptproto_video_models.sql` 和 `V239__gptproto_seedance_25.sql` 注册四个停用的模型。`V240__gptproto_video_pricing.sql` 复制 MAGI 2 当前有效的通用按秒积分价和内部成本配置，为四个模型发布各自的价格版本。发布后核对价格和凭证，再启用模型。线上核对时积分价为 105 积分/秒、0 积分/次；复制的成本是平台暂用记账配置。凭证由服务端环境变量配置。

2026-12-16 的生产出口测试对每个模型提交了一次 5 秒生成，四个任务均返回 `succeeded` 和 MP4。测试只访问 GPTProto，未创建平台订单或积分扣款。
