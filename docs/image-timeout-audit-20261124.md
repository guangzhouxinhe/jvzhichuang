# 生图超时只读核对（2026-11-24）

下载线上 current/backend JAR 中 XiongXiongAiAdapter.class，使用本地 JDK17 javap反汇编：HttpRequest.Builder.timeout 前的字节码为long10 + Duration.ofMinutes，连接超时为long10 + ofSeconds。不是只对照源码。

运行进程参数未发现timeout/proxy覆盖，进程环境及shared/env未发现TIMEOUT/PROXY覆盖。模型5已发布参数timeout_seconds=60；模型6、7无参数行，图片适配器自身使用固定600秒。

nginx配置发现proxy_read_timeout 600s、proxy_send_timeout 90s；异步后台向供应商发出的Java请求不经过浏览器至本机Nginx的响应链。

执行3的最后一次尝试在180秒失败，READING_DATA说明响应体读取期间发生异常，当前日志未保留底层异常堆栈。未发现本地生图180秒限制，不能证明一定是中转；仍需下一次受控调用的异常原因/网络观测来定位断开方。本次未更改超时或重复付费请求。
