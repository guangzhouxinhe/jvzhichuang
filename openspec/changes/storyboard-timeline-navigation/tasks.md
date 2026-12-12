# 分镜时间导轨 Implementation Plan

> 后续实施使用 superpowers:executing-plans 逐项执行；本轮仅规划，不启动实现。所有复选框保持未完成，直到有对应验证证据。

**Goal:** 在现有分镜串播中提供诚实的累计时间导航、跨镜头定位与编辑返回恢复。

**Architecture:** 工作台管理镜头身份和导航意图，播放器报告实际局部时间，纯函数构建累计时间模型，独立导轨负责可访问交互。未知媒体时长明确降级为预计值，不依赖真实整集合成。

**Tech Stack:** React 19、TypeScript、Umi Max、现有 antd/icons、Vitest、Testing Library。

**Spec:** `specs/storyboard-timeline-navigation/spec.md` 与 `design.md`。

## Global Constraints

- Node >=22；使用现有 package-lock.json；不新增剪辑引擎或数据库表。
- 不改生成、选定、下载、合成语义；导航不能发起业务写入。
- 仅加载当前集的分页及有界媒体摘要，保留租户/项目权限与过期响应隔离。
- 保留并发改动；不自动提交、部署或归档。测试不能以真实付费生成作为夹具。
- 以下相对源码路径均以 `frontend/src/pages/projects/production-workbench/` 为基准；命令在 `frontend/` 执行。
- 每个实现任务先补测试并确认预期失败，再作最小实现并通过该测试；若已有失败，先记录基线，不能声称全量通过。

## 1. P0 素材口径与实施基线

- [x] 1.0 实施前对照 `production-review-20261205.md` 复查线上入口与视频页资源指纹；记录已验证的换行网格/串播基线及尚未验证的登录态和后端能力。验证：evidence.md 明确区分发布代码、浏览器实测和后端证据，不以本地代码冒充线上实现。

- [x] 1.1 重读目标文件、相关调用方及 git diff，记录用户现有修改范围；执行 `npm run test -- src/pages/projects/production-workbench/video-workbench-state.test.ts src/pages/projects/production-workbench/VideoPreviewPlayer.test.tsx src/pages/projects/production-workbench/video-workbench.test.tsx`，把基线结果写入本变更 `evidence.md`。
- [x] 1.2 跟踪 `getShotState`、`service.ts` 的当前视频/合成结果字段及后端时长写入点；在 `evidence.md` 列出每个源的稳定身份、封面关联和实测/预计依据。验证：每一项给出源码位置；不明来源明确按预计处理，不需要生产访问才能推进。
- [x] 1.3 在 `video-workbench-state.test.ts` 加入当前结果不在历史首屏、合成视频与原视频封面不同、历史兜底但未选定、签名 URL 刷新四类测试；调整解析输出使元数据与播放身份一致。验证：定向测试通过，未修改正式选定视频和下载判定；同步记录实际内部类型。

## 2. 时间模型

接口遵循 design.md 的 `TimelineInput`、`TimelineSegment`、`SeekTarget`。

- [x] 2.1 新建 `video-timeline-state.test.ts`，覆盖累计区间、零/负/NaN 输入、空列表、边界及终点；确认失败后新建 `video-timeline-state.ts` 实现 `buildTimeline`、`locateTimelineTime`。验证：运行 `npm run test -- src/pages/projects/production-workbench/video-timeline-state.test.ts` 通过。
- [x] 2.2 为实长更新后的局部位置保持、时长缩短钳制和插入镜头后的稳定 ID 定位补测试并实现重算规则。验证：15/12/10 秒序列中全局 20 秒对应第二镜头局部 5 秒；第一镜头变为 16 秒后仍是同镜头局部 5 秒，全局变为 21 秒。

核心测试示例（写入测试文件时从新模块导入函数）：

```ts
const segments = buildTimeline([
  { storyboardId: 11, durationSeconds: 15, estimated: false },
  { storyboardId: 22, durationSeconds: 12, estimated: false },
  { storyboardId: 33, durationSeconds: 10, estimated: true },
]);
expect(locateTimelineTime(segments, 15)).toEqual({ storyboardId: 22, localTime: 0 });
expect(locateTimelineTime(segments, 20)).toEqual({ storyboardId: 22, localTime: 5 });
expect(locateTimelineTime(segments, 100)).toEqual({ storyboardId: 33, localTime: 10 });
expect(locateTimelineTime([], 0)).toBeUndefined();
```

## 3. 播放器定位契约

修改 `VideoPreviewPlayer.tsx` 与其测试；可选接口见 design.md，不破坏未接入的调用方。

- [x] 3.1 添加带 playbackKey 的 `onPlaybackSnapshot`，真实媒体时间来自 video 事件、缺片来自现有预演计时器。验证：测试确认真实视频与缺片的 measured 值不同，NaN/Infinity metadata 不成为实测时长。
- [x] 3.2 添加 `seekRequest` 和 `onSeekApplied`，目标媒体 metadata 就绪后应用局部时间；同片及缺片可即时定位。验证：测试先发 seek 再触发 loadedmetadata，断言实际 `currentTime` 和回执匹配最新 requestId。
- [x] 3.3 测试并实现快速重复 seek、相同 URL 不同 playbackKey、切集时旧 loadedmetadata/onPause/play 拒绝事件隔离。验证：旧事件不覆盖新位置、不暂停新视频；错误暂停且可重试，不变成缺片成功预演。
- [x] 3.4 保留内部单镜头进度条，补充局部定位回报使其与导轨双向同步，分别标明镜头时间与本集累计时间；验证：预计累计时长不覆盖单镜实长，任一控件定位不会循环触发 seek，原默认播放器和整集模式不受影响，全部 `VideoPreviewPlayer.test.tsx` 通过。

## 4. 导轨组件与布局

新建 `VideoStoryboardTimeline.tsx` 和对应测试；修改 `video-workbench.css`。组件消费累计片段及当前时间，只输出定位/筛选/缩放意图，不持有视频元素。

- [x] 4.1 写比例宽度、原始编号和预计状态测试，然后实现刻度、单封面片段、选中态与播放头；验证：15/12/10 秒宽度比例不受标题或状态变化影响，封面加载失败仍可定位。
- [x] 4.2 写标题点击起点、片段/刻度点击局部位置测试并实现；验证：内部 15 秒边界命中第二镜头，不把片段装饰间距计入时间。
- [x] 4.3 写 pointer 拖动、取消、拖动期间时长更新测试并实现快照映射；验证：拖动不连续切换加载所有视频，只在释放时应用最新目标，取消回原位；焦点/指针离开可正确结束交互。已覆盖 pointer down/move/up、pointercancel 恢复拖动前目标，并确认 TypeScript、lint 和 5 项导轨测试通过。
- [x] 4.4 实现 fit/2x/4x/8x 缩放与时间锚点保持，筛选突出及下一匹配；验证：筛选不改变 start/end，零匹配不清空轨道，缩放不移动选中时间。
- [x] 4.5 添加 slider 键盘、可见焦点、状态非纯颜色呈现、手动滚动暂停跟随及回到播放头；验证：方向键 1 秒、Home/End 有效，文本输入不被拦截，减少动态效果偏好受尊重。更新 design.md 记录最终交互差异。

## 5. 工作台编排与返回恢复

修改 `video-workbench.tsx`、状态文件及对应测试；只替换单镜模式底部序列。

- [x] 5.1 接入导轨、时间模型和播放器命令，实现跨镜定位、自动连续播放及末镜停止。验证：含真实片段与缺片的串播测试通过；播放中点击定位继续播放，暂停中定位仍暂停。
- [x] 5.2 补集加载代次隔离，隐藏页面或打开任务抽屉时暂停；验证：慢集响应隔离、任务抽屉暂停回归、播放器 metadata/seek 竞态测试通过；后台可见性恢复仍保持暂停。
- [x] 5.3 按用户/租户/项目隔离会话导航状态，存集号、镜头 ID、素材 ID、局部时间及缩放；验证：编辑返回恢复位置，旧/损坏存储安全降级，换用户/租户不恢复前用户位置，无 URL 写入存储。
- [x] 5.4 处理插入、删除、换源、缩短时长和轮询；验证：稳定 ID 重算/删除回退 helper 测试、媒体身份变化归零、短媒体 seek 钳制及历史兜底轮询保持测试通过。
- [x] 5.5 保留整集播放器但不显示分镜导轨，返回串播恢复原位置且暂停；验证：既有整集预览/下载测试通过，只读用户可以导航但不能创建任务，导航测试中所有生成/合成/选定/下载 mock 调用次数为 0。

## 6. 集成验收与交付

- [x] 6.1 执行 `npm run test -- src/pages/projects/production-workbench`、`npm run tsc`、`npm run lint`、`npx antd lint ./src` 和 `npm run build`；在 evidence.md 记录命令、结果及与基线对比，不将既有失败掩盖为通过。
- [x] 6.2 使用本地固定测试媒体在浏览器检查 1440x900、1920x1080、375x812、1280x600 视口，截图核验导轨/播放器/控件无遮挡、无页面横向溢出；对照线上网格基线验收横向浏览、筛选不隐藏片段、单镜进度与累计时间同步。验证键盘定位、编辑返回、拖动后暂停/继续和切集，禁止为验收提交付费生成任务。
- [x] 6.3 用 100 个分镜且混合缺片/失败/预计时长的测试集检查性能和请求；验证同时仅有一个活动播放 video、不加载全项目历史、不为所有镜头启动媒体探测、手动滚动不被抢回。记录慢媒体及加载失败处理。
- [x] 6.4 对照规格逐项记录验收证据，审查最终 diff 仅包含授权范围，列明生产尚未验证项和前端回滚文件清单；验证每条 requirement 有对应测试或浏览器证据。浏览器认证验收仍未完成，已由本地固定数据浏览器证据替代布局/交互部分，生产登录态与后端能力继续列为未验证项。

## Workflow follow-up

- 用户确认实施后才开始任务 1；计划完成不等于代码完成。
- 实施验收后单独取得部署授权；上线验收不能由本地构建通过代替。
- 多帧胶片和成片版本分段映射另开变更，后者先核验真实合成链路。
- 所有实施任务与验收完成后再按项目流程归档。
